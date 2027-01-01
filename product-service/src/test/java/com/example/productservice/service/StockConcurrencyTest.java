package com.example.productservice.service;

import com.example.productservice.cache.StockCacheClient;
import com.example.productservice.config.StockScriptConfig;
import com.example.productservice.dto.request.StockDecreaseRequest;
import com.example.productservice.dto.request.StockRestoreRequest;
import com.example.productservice.exception.ErrorCode;
import com.example.productservice.exception.VitaQueueException;
import com.example.productservice.jpa.ProductEntity;
import com.example.productservice.jpa.ProductRepository;
import com.example.productservice.jpa.ProductStockEntity;
import com.example.productservice.jpa.ProductStockRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.redisson.spring.data.connection.RedissonConnectionFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.StreamSupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 실제 Redis(Testcontainers)에서 재고 차감의 동시성을 검증한다.
 * DB는 Mock으로 대체한다 (주문 경로는 Redis만 사용).
 */
@Testcontainers
@SpringBootTest(classes = StockConcurrencyTest.TestConfig.class)
class StockConcurrencyTest {

    private static final Long USER = 7L;

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    @Configuration
    @Import({StockService.class, RedisService.class, StockCacheClient.class, StockScriptConfig.class})
    static class TestConfig {
        @Bean(destroyMethod = "shutdown")
        RedissonClient redissonClient() {
            Config config = new Config();
            config.useSingleServer().setAddress("redis://" + REDIS.getHost() + ":" + REDIS.getMappedPort(6379));
            return Redisson.create(config);
        }

        @Bean
        StringRedisTemplate stringRedisTemplate(RedissonClient redissonClient) {
            return new StringRedisTemplate(new RedissonConnectionFactory(redissonClient));
        }
    }

    @MockBean ProductRepository productRepository;
    @MockBean ProductStockRepository productStockRepository;

    @Autowired StockService stockService;
    @Autowired StockCacheClient stockCacheClient;
    @Autowired StringRedisTemplate redisTemplate;

    @BeforeEach
    void flush() {
        redisTemplate.getConnectionFactory().getConnection().serverCommands().flushAll();
        // 기본은 모든 상품이 일반 상품(항상 판매 중)
        when(productRepository.findAllById(any())).thenAnswer(invocation -> {
            Iterable<Long> ids = invocation.getArgument(0);
            return StreamSupport.stream(ids.spliterator(), false).map(id -> product(id, false, null)).toList();
        });
    }

    @Test
    @DisplayName("재고 100개에 주문 1,000건과 상품 조회가 동시에 들어와도 정확히 100건만 성공한다")
    void noOversellUnderConcurrentOrdersAndReads() throws Exception {
        long productId = 1L;
        stockCacheClient.initStockIfAbsent(productId, 100);
        // 조회 중 캐시 미스가 나더라도 DB 값(100)으로 덮어쓰면 안 된다는 것까지 확인하기 위해 DB 재고도 둔다
        when(productStockRepository.findByProductId(anyLong()))
                .thenReturn(Optional.of(new ProductStockEntity().of(productId, 100)));

        int orders = 1_000;
        ExecutorService pool = Executors.newFixedThreadPool(64);
        CountDownLatch ready = new CountDownLatch(1);
        AtomicInteger success = new AtomicInteger();
        AtomicInteger notEnough = new AtomicInteger();
        AtomicBoolean reading = new AtomicBoolean(true);
        AtomicInteger reads = new AtomicInteger();

        // 동시 조회 스레드 (예전 구현은 조회가 재고를 덮어써 초과 판매가 났다)
        ExecutorService readers = Executors.newFixedThreadPool(8);
        for (int i = 0; i < 8; i++) {
            readers.submit(() -> {
                while (reading.get()) {
                    stockService.getProductStockByProductId(productId);
                    reads.incrementAndGet();
                }
            });
        }

        CompletableFuture<?>[] futures = new CompletableFuture[orders];
        for (int i = 0; i < orders; i++) {
            futures[i] = CompletableFuture.runAsync(() -> {
                try {
                    ready.await();
                    stockService.decreaseStocks(USER, List.of(item(productId, 1)));
                    success.incrementAndGet();
                } catch (VitaQueueException e) {
                    if (e.getErrorCode() == ErrorCode.STOCK_NOT_ENOUGH) notEnough.incrementAndGet();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }, pool);
        }
        ready.countDown();
        CompletableFuture.allOf(futures).get(60, TimeUnit.SECONDS);
        reading.set(false);
        readers.shutdown();
        readers.awaitTermination(10, TimeUnit.SECONDS);
        pool.shutdown();

        assertThat(reads.get()).isPositive();
        assertThat(success.get()).isEqualTo(100);
        assertThat(notEnough.get()).isEqualTo(900);
        assertThat(redisTemplate.opsForValue().get("product-Stock:" + productId)).isEqualTo("0");
    }

    @Test
    @DisplayName("Redis에 재고 키가 없으면 DB 값으로 채운 뒤 차감한다")
    void decreaseLoadsFromDbWhenKeyMissing() {
        when(productStockRepository.findByProductId(2L))
                .thenReturn(Optional.of(new ProductStockEntity().of(2L, 5)));

        stockService.decreaseStocks(USER, List.of(item(2L, 2)));

        assertThat(redisTemplate.opsForValue().get("product-Stock:2")).isEqualTo("3");
    }

    @Test
    @DisplayName("Redis에도 DB에도 재고가 없으면 재고 부족이 아니라 재고 없음(404)으로 응답한다")
    void decreaseWithoutAnyStockIsNotFound() {
        when(productStockRepository.findByProductId(3L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> stockService.decreaseStocks(USER, List.of(item(3L, 1))))
                .isInstanceOfSatisfying(VitaQueueException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.PRODUCT_STOCK_NOT_FOUND));
    }

    @Test
    @DisplayName("0 이하 수량으로는 차감·복구할 수 없다 (음수 차감이 재고를 늘리지 않게)")
    void rejectsNonPositiveQuantity() {
        stockCacheClient.initStockIfAbsent(4L, 10);

        assertThatThrownBy(() -> stockService.decreaseStocks(USER, List.of(item(4L, -5)))).isInstanceOf(VitaQueueException.class);
        assertThatThrownBy(() -> stockService.restoreStocks(4L, USER, List.of(restore(4L, 0)))).isInstanceOf(VitaQueueException.class);
        assertThat(redisTemplate.opsForValue().get("product-Stock:4")).isEqualTo("10");
    }

    @Test
    @DisplayName("초기 적재(SET NX)는 이미 차감된 재고를 덮어쓰지 않는다")
    void initDoesNotOverwrite() {
        stockCacheClient.initStockIfAbsent(5L, 10);
        stockService.decreaseStocks(USER, List.of(item(5L, 3)));

        boolean written = stockCacheClient.initStockIfAbsent(5L, 10);

        assertThat(written).isFalse();
        assertThat(redisTemplate.opsForValue().get("product-Stock:5")).isEqualTo("7");
    }

    @Test
    @DisplayName("여러 상품 중 하나라도 부족하면 아무 상품도 차감하지 않는다 (상품 순서와 무관)")
    void decreaseAll_oneNotEnough_changesNothing() {
        stockCacheClient.initStockIfAbsent(10L, 10);
        stockCacheClient.initStockIfAbsent(11L, 0);

        assertRejected(ErrorCode.STOCK_NOT_ENOUGH, item(10L, 1), item(11L, 1));
        assertRejected(ErrorCode.STOCK_NOT_ENOUGH, item(11L, 1), item(10L, 1));

        assertThat(stockOf(10L)).isEqualTo("10");
        assertThat(stockOf(11L)).isEqualTo("0");
    }

    @Test
    @DisplayName("A 100개, B 50개에 A+B 주문 200건이 동시에 들어오면 50건만 성공하고 A는 50개가 남는다")
    void decreaseAll_concurrent_noPartialDecrease() throws Exception {
        stockCacheClient.initStockIfAbsent(10L, 100);
        stockCacheClient.initStockIfAbsent(11L, 50);

        ExecutorService pool = Executors.newFixedThreadPool(64);
        CountDownLatch ready = new CountDownLatch(1);
        AtomicInteger success = new AtomicInteger();
        AtomicInteger notEnough = new AtomicInteger();
        CompletableFuture<?>[] futures = new CompletableFuture[200];
        for (int i = 0; i < futures.length; i++) {
            futures[i] = CompletableFuture.runAsync(() -> {
                try {
                    ready.await();
                    stockService.decreaseStocks(USER, List.of(item(10L, 1), item(11L, 1)));
                    success.incrementAndGet();
                } catch (VitaQueueException e) {
                    if (e.getErrorCode() == ErrorCode.STOCK_NOT_ENOUGH) notEnough.incrementAndGet();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }, pool);
        }
        ready.countDown();
        CompletableFuture.allOf(futures).get(60, TimeUnit.SECONDS);
        pool.shutdown();

        assertThat(success.get()).isEqualTo(50);
        assertThat(notEnough.get()).isEqualTo(150);
        assertThat(stockOf(10L)).isEqualTo("50");
        assertThat(stockOf(11L)).isEqualTo("0");
    }

    @Test
    @DisplayName("같은 상품이 두 번 담기면 수량을 합쳐서 판정한다")
    void decreaseAll_sameProductTwice_isSummed() {
        stockCacheClient.initStockIfAbsent(10L, 1);

        assertRejected(ErrorCode.STOCK_NOT_ENOUGH, item(10L, 1), item(10L, 1));

        assertThat(stockOf(10L)).isEqualTo("1");
    }

    @Test
    @DisplayName("일부 상품만 Redis에 키가 없으면 DB 값으로 채운 뒤 전부 차감한다")
    void decreaseAll_loadsMissingKeyFromDb() {
        stockCacheClient.initStockIfAbsent(10L, 10);
        when(productStockRepository.findByProductId(11L))
                .thenReturn(Optional.of(new ProductStockEntity().of(11L, 5)));

        stockService.decreaseStocks(USER, List.of(item(10L, 2), item(11L, 2)));

        assertThat(stockOf(10L)).isEqualTo("8");
        assertThat(stockOf(11L)).isEqualTo("3");
    }

    @Test
    @DisplayName("0 이하 수량이 하나라도 섞이면 아무 상품도 차감하지 않는다 (합계가 양수여도)")
    void decreaseAll_rejectsNonPositiveQuantity() {
        stockCacheClient.initStockIfAbsent(10L, 10);

        assertRejected(ErrorCode.STOCK_DECREASE_NEGATIVE, item(10L, 5), item(10L, -4));

        assertThat(stockOf(10L)).isEqualTo("10");
    }

    @Test
    @DisplayName("오픈 전 상품이 하나라도 있으면 아무 상품도 차감하지 않는다")
    void decreaseAll_beforeOpen_changesNothing() {
        stockCacheClient.initStockIfAbsent(20L, 10);
        stockCacheClient.initStockIfAbsent(21L, 10);
        doReturn(List.of(product(20L, false, null), product(21L, true, Instant.now().plusSeconds(60))))
                .when(productRepository).findAllById(any());

        assertRejected(ErrorCode.SALE_NOT_OPEN, item(20L, 1), item(21L, 1));

        assertThat(stockOf(20L)).isEqualTo("10");
        assertThat(stockOf(21L)).isEqualTo("10");
    }

    @Test
    @DisplayName("오픈 전에는 거절하고, 오픈 후에는 차감한다")
    void decrease_followsOpenTime() {
        stockCacheClient.initStockIfAbsent(12L, 10);
        when(productStockRepository.findByProductId(12L)).thenReturn(Optional.of(new ProductStockEntity().of(12L, 10)));
        doReturn(List.of(product(12L, true, Instant.now().plusSeconds(60)))).when(productRepository).findAllById(any());
        assertThatThrownBy(() -> stockService.decreaseStocks(USER, List.of(item(12L, 1))))
                .isInstanceOfSatisfying(VitaQueueException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.SALE_NOT_OPEN));
        assertThat(stockOf(12L)).isEqualTo("10");

        doReturn(List.of(product(12L, true, Instant.now().minusSeconds(1)))).when(productRepository).findAllById(any());
        stockService.decreaseStocks(USER, List.of(item(12L, 1)));
        assertThat(stockOf(12L)).isEqualTo("9");

        // 한 번 열린 것을 확인한 상품은 다시 조회하지 않는다 (거절 1번 + 첫 성공 1번 + 구매 제한 적재 1번)
        stockService.decreaseStocks(USER, List.of(item(12L, 1)));
        assertThat(stockOf(12L)).isEqualTo("8");
        verify(productRepository, times(3)).findAllById(any());
    }

    @Test
    @DisplayName("같은 주문의 복구 요청이 동시에 50번 와도 재고는 한 번만 늘어난다")
    void restore_sameOrderConcurrently_onlyOnce() {
        stockCacheClient.initStockIfAbsent(10L, 0);
        stockCacheClient.initStockIfAbsent(11L, 0);

        ExecutorService pool = Executors.newFixedThreadPool(50);
        CompletableFuture<?>[] futures = new CompletableFuture[50];
        for (int i = 0; i < futures.length; i++) {
            futures[i] = CompletableFuture.runAsync(
                    () -> stockService.restoreStocks(1L, USER, List.of(restore(10L, 1), restore(11L, 2))), pool);
        }
        CompletableFuture.allOf(futures).join();
        pool.shutdown();

        assertThat(stockOf(10L)).isEqualTo("1");
        assertThat(stockOf(11L)).isEqualTo("2");

        stockService.restoreStocks(2L, USER, List.of(restore(10L, 1)));   // 다른 주문은 따로 복구된다
        assertThat(stockOf(10L)).isEqualTo("2");
    }

    @Test
    @DisplayName("복구할 수 없는 상품이 있으면 아무것도 복구하지 않고, 원인을 고친 뒤 다시 요청하면 한 번만 복구된다")
    void restore_failsAsAWhole_andCanBeRetried() {
        stockCacheClient.initStockIfAbsent(10L, 9);
        when(productStockRepository.findByProductId(11L)).thenReturn(Optional.empty());

        for (int i = 0; i < 3; i++) {
            assertThatThrownBy(() -> stockService.restoreStocks(1L, USER, List.of(restore(10L, 1), restore(11L, 1))))
                    .isInstanceOf(VitaQueueException.class);
        }
        assertThat(stockOf(10L)).isEqualTo("9");

        stockCacheClient.initStockIfAbsent(11L, 9);
        stockService.restoreStocks(1L, USER, List.of(restore(10L, 1), restore(11L, 1)));
        stockService.restoreStocks(1L, USER, List.of(restore(10L, 1), restore(11L, 1)));
        assertThat(stockOf(10L)).isEqualTo("10");
        assertThat(stockOf(11L)).isEqualTo("10");
    }

    @Test
    @DisplayName("1인당 1개 상품에 한 사람이 동시에 50번 요청해도 1개만 사고, 다른 사람은 살 수 있다")
    void limit_sameUserConcurrently_buysOnlyOne() {
        givenLimited(30L, 10, 1);

        ExecutorService pool = Executors.newFixedThreadPool(50);
        AtomicInteger success = new AtomicInteger();
        AtomicInteger exceeded = new AtomicInteger();
        CompletableFuture<?>[] futures = new CompletableFuture[50];
        for (int i = 0; i < futures.length; i++) {
            futures[i] = CompletableFuture.runAsync(() -> {
                try {
                    stockService.decreaseStocks(USER, List.of(item(30L, 1)));
                    success.incrementAndGet();
                } catch (VitaQueueException e) {
                    if (e.getErrorCode() == ErrorCode.PURCHASE_LIMIT_EXCEEDED) exceeded.incrementAndGet();
                }
            }, pool);
        }
        CompletableFuture.allOf(futures).join();
        pool.shutdown();

        assertThat(success.get()).isEqualTo(1);
        assertThat(exceeded.get()).isEqualTo(49);
        stockService.decreaseStocks(8L, List.of(item(30L, 1)));
        assertThat(stockOf(30L)).isEqualTo("8");
    }

    @Test
    @DisplayName("한 번에 제한보다 많이 담거나 같은 상품을 나눠 담아도 거절하고, 함께 담은 상품도 차감하지 않는다")
    void limit_exceededInOneOrder_changesNothing() {
        givenLimited(30L, 10, 1);
        givenLimited(31L, 10, 0);   // 제한 없는 일반 상품

        assertRejected(ErrorCode.PURCHASE_LIMIT_EXCEEDED, item(30L, 2));
        assertRejected(ErrorCode.PURCHASE_LIMIT_EXCEEDED, item(30L, 1), item(30L, 1));
        assertRejected(ErrorCode.PURCHASE_LIMIT_EXCEEDED, item(31L, 1), item(30L, 2));

        assertThat(stockOf(30L)).isEqualTo("10");
        assertThat(stockOf(31L)).isEqualTo("10");
        stockService.decreaseStocks(USER, List.of(item(31L, 10)));
        assertThat(stockOf(31L)).isEqualTo("0");
    }

    @Test
    @DisplayName("취소하면 산 만큼만 다시 살 수 있다. 같은 복구 요청이 또 와도 산 수량은 한 번만 줄어든다")
    void limit_restoredOnce() {
        givenLimited(30L, 10, 2);
        stockService.decreaseStocks(USER, List.of(item(30L, 1)));
        stockService.decreaseStocks(USER, List.of(item(30L, 1)));

        stockService.restoreStocks(1L, USER, List.of(restore(30L, 1)));
        stockService.restoreStocks(1L, USER, List.of(restore(30L, 1)));

        stockService.decreaseStocks(USER, List.of(item(30L, 1)));
        assertRejected(ErrorCode.PURCHASE_LIMIT_EXCEEDED, item(30L, 1));
        assertThat(stockOf(30L)).isEqualTo("8");
    }

    @Test
    @DisplayName("판매 중에 제한을 바꾸면 다음 주문부터 적용되고, 늦게 온 초기 적재가 바꾼 값을 덮어쓰지 않는다")
    void limit_changedDuringSale() {
        givenLimited(30L, 10, 1);
        stockService.decreaseStocks(USER, List.of(item(30L, 1)));

        stockCacheClient.updatePurchaseLimit(30L, 2);
        stockCacheClient.initPurchaseLimitIfAbsent(30L, 1);
        stockService.decreaseStocks(USER, List.of(item(30L, 1)));

        stockCacheClient.updatePurchaseLimit(30L, 1);
        assertRejected(ErrorCode.PURCHASE_LIMIT_EXCEEDED, item(30L, 1));
        assertThat(stockOf(30L)).isEqualTo("8");
    }

    @Test
    @DisplayName("제한 키가 없으면 DB 값으로 채운다. 값이 없는 예전 선착순 상품은 1개로 본다")
    void limit_loadedFromDbWhenKeyMissing() {
        stockCacheClient.initStockIfAbsent(32L, 10);
        ProductEntity old = ProductEntity.builder().id(32L).isFlashSale(true).startAt(Instant.EPOCH).build();
        doReturn(List.of(old)).when(productRepository).findAllById(any());

        stockService.decreaseStocks(USER, List.of(item(32L, 1)));
        assertRejected(ErrorCode.PURCHASE_LIMIT_EXCEEDED, item(32L, 1));
    }

    private void givenLimited(Long productId, int stock, int limit) {
        stockCacheClient.initStockIfAbsent(productId, stock);
        stockCacheClient.initPurchaseLimitIfAbsent(productId, limit);
    }

    private static StockRestoreRequest.Item restore(Long productId, Integer quantity) {
        return new StockRestoreRequest.Item(productId, quantity);
    }

    private static ProductEntity product(Long id, boolean flashSale, Instant startAt) {
        return ProductEntity.builder().id(id).isFlashSale(flashSale).startAt(startAt).purchaseLimit(flashSale ? 10 : null).build();
    }

    private void assertRejected(ErrorCode expected, StockDecreaseRequest.Item... items) {
        assertThatThrownBy(() -> stockService.decreaseStocks(USER, List.of(items)))
                .isInstanceOfSatisfying(VitaQueueException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(expected));
    }

    private static StockDecreaseRequest.Item item(Long productId, Integer quantity) {
        return new StockDecreaseRequest.Item(productId, quantity);
    }

    private String stockOf(Long productId) {
        return redisTemplate.opsForValue().get("product-Stock:" + productId);
    }
}
