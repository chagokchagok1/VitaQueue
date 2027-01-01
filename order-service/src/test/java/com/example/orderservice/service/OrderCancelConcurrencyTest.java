package com.example.orderservice.service;

import com.example.orderservice.client.ProductServiceAdapter;
import com.example.orderservice.exception.ErrorCode;
import com.example.orderservice.exception.VitaQueueException;
import com.example.orderservice.jpa.*;
import com.example.orderservice.scheduler.OrderStatusScheduler;
import com.example.orderservice.scheduler.UnpaidOrderScheduler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** 조건부 상태 변경은 DB의 행 잠금에 기대므로 실제 MySQL(Testcontainers)에서 검증한다. */
@Testcontainers
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ContextConfiguration(classes = OrderCancelConcurrencyTest.TestConfig.class)
@Transactional(propagation = Propagation.NOT_SUPPORTED)   // 서비스가 실제로 커밋·롤백하게 한다
class OrderCancelConcurrencyTest {

    @Container
    @SuppressWarnings("resource")
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:latest")
            // Testcontainers 기본 설정의 innodb_log_file_size는 최신 MySQL에서 없어져 서버가 시작되지 않는다
            .withConfigurationOverride("mysql-conf")
            .withStartupTimeoutSeconds(60)
            .withStartupAttempts(1);

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);
    }

    @Configuration
    @EntityScan(basePackageClasses = OrderEntity.class)
    @EnableJpaRepositories(basePackageClasses = OrderRepository.class)
    @Import({OrderCancelService.class, SlowPaymentService.class})
    static class TestConfig {
    }

    /** 결제 결과와 걸리는 시간을 테스트가 정한다 */
    static class SlowPaymentService extends PaymentService {
        SlowPaymentService(OrderRepository orderRepository) {
            super(orderRepository, Duration.ofMinutes(5));
        }

        @Override
        boolean simulateFailure() {
            PAYMENT_STARTED.get().countDown();
            sleep(PAYMENT_MILLIS.get());
            return PAYMENT_FAILS.get();
        }
    }

    private static final Long USER = 7L;

    // 트랜잭션 프록시를 거치지 않고 결제 결과와 시간을 정하기 위해 static으로 둔다
    private static final AtomicBoolean PAYMENT_FAILS = new AtomicBoolean();
    private static final AtomicLong PAYMENT_MILLIS = new AtomicLong();
    private static final AtomicReference<CountDownLatch> PAYMENT_STARTED = new AtomicReference<>();

    @BeforeEach
    void resetPayment() {
        PAYMENT_FAILS.set(false);
        PAYMENT_MILLIS.set(0);
        PAYMENT_STARTED.set(new CountDownLatch(1));
    }

    @MockBean ProductServiceAdapter productServiceAdapter;
    @Autowired OrderRepository orderRepository;
    @Autowired OrderProductRepository orderProductRepository;
    @Autowired OrderCancelService orderCancelService;
    @Autowired PaymentService paymentService;

    @Test
    @DisplayName("같은 주문을 동시에 10번 취소해도 한 번만 성공하고 재고 복구도 한 번만 요청한다")
    void concurrentCancel_onlyOneSucceeds() {
        Long orderId = paidOrder();
        // 첫 취소가 커밋하기 전에 나머지가 도착하도록 복구를 느리게 한다
        doAnswer(invocation -> { Thread.sleep(500); return null; }).when(productServiceAdapter).restoreStocks(any());

        AtomicInteger success = new AtomicInteger();
        AtomicInteger rejected = new AtomicInteger();
        CompletableFuture<?>[] futures = new CompletableFuture[10];
        for (int i = 0; i < futures.length; i++) {
            futures[i] = CompletableFuture.runAsync(() -> {
                try {
                    orderCancelService.cancelOrder(orderId, USER);
                    success.incrementAndGet();
                } catch (VitaQueueException e) {
                    if (e.getErrorCode() == ErrorCode.ORDER_CANCELLATION_NOT_ALLOWED) rejected.incrementAndGet();
                }
            }, command -> new Thread(command).start());
        }
        CompletableFuture.allOf(futures).join();

        assertThat(success.get()).isEqualTo(1);
        assertThat(rejected.get()).isEqualTo(9);
        verify(productServiceAdapter, times(1)).restoreStocks(argThat(request -> request.userId().equals(USER)));
        assertThat(statusOf(orderId)).isEqualTo(OrderStatus.CANCELLED);
        assertThat(orderProductRepository.findByOrderId(orderId)).extracting(OrderProductEntity::getStatus)
                .containsOnly(OrderStatus.CANCELLED);
    }

    @Test
    @DisplayName("재고 복구가 실패하면 주문은 결제 완료로 남고, 다시 취소할 수 있다")
    void failedRestore_canBeCancelledAgain() {
        Long orderId = paidOrder();
        doThrow(new VitaQueueException(ErrorCode.PRODUCT_STOCK_NOT_FOUND)).doNothing()
                .when(productServiceAdapter).restoreStocks(any());

        assertThatThrownBy(() -> orderCancelService.cancelOrder(orderId, USER)).isInstanceOf(VitaQueueException.class);
        assertThat(statusOf(orderId)).isEqualTo(OrderStatus.PAYMENT_SUCCESS);

        orderCancelService.cancelOrder(orderId, USER);
        assertThat(statusOf(orderId)).isEqualTo(OrderStatus.CANCELLED);
    }

    @Test
    @DisplayName("배송 스케줄러가 주문을 읽은 직후 취소되면, 취소를 배송 중으로 덮어쓰지 않는다")
    void scheduler_doesNotOverwriteCancel() {
        Long orderId = paidOrder();
        OrderRepository cancelledAfterRead = mock(OrderRepository.class, delegatesTo(orderRepository));
        doAnswer(invocation -> {
            List<OrderEntity> orders = orderRepository.findAllByStatusAndRegisteredAtBefore(
                    invocation.getArgument(0), invocation.getArgument(1));
            assertThat(orders).extracting(OrderEntity::getId).contains(orderId);
            orderCancelService.cancelOrder(orderId, USER);
            return orders;
        }).when(cancelledAfterRead).findAllByStatusAndRegisteredAtBefore(eq(OrderStatus.PAYMENT_SUCCESS), any());

        new OrderStatusScheduler(cancelledAfterRead, orderProductRepository).updateOrderStatuses();

        assertThat(statusOf(orderId)).isEqualTo(OrderStatus.CANCELLED);
    }

    @Test
    @DisplayName("결제하는 동안 만료 처리가 오면 기다렸다가 건너뛴다: 결제만 성공하고 재고는 돌아가지 않는다")
    void expireDuringPayment_paymentWins() throws Exception {
        Long orderId = order(OrderStatus.PAYMENT_ENTERED);
        PAYMENT_MILLIS.set(500);

        CompletableFuture<String> payment = CompletableFuture.supplyAsync(() -> paymentService.processPayment(orderId, USER));
        assertThat(PAYMENT_STARTED.get().await(10, TimeUnit.SECONDS)).isTrue();

        assertThat(orderCancelService.expireOrder(orderId)).isFalse();
        payment.join();
        assertThat(statusOf(orderId)).isEqualTo(OrderStatus.PAYMENT_SUCCESS);
        verify(productServiceAdapter, never()).restoreStocks(any());
    }

    @Test
    @DisplayName("만료 처리하는 동안 결제가 오면 결제는 거절된다")
    void paymentDuringExpire_expireWins() throws Exception {
        Long orderId = order(OrderStatus.PAYMENT_ENTERED);
        CountDownLatch restoring = new CountDownLatch(1);
        doAnswer(invocation -> { restoring.countDown(); sleep(500); return null; }).when(productServiceAdapter).restoreStocks(any());

        CompletableFuture<Boolean> expire = CompletableFuture.supplyAsync(() -> orderCancelService.expireOrder(orderId));
        assertThat(restoring.await(10, TimeUnit.SECONDS)).isTrue();

        assertThatThrownBy(() -> paymentService.processPayment(orderId, USER))
                .isInstanceOfSatisfying(VitaQueueException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INVALID_ORDER_FOR_PAYMENT));
        assertThat(expire.join()).isTrue();
        assertThat(statusOf(orderId)).isEqualTo(OrderStatus.CANCELLED);
    }

    @Test
    @DisplayName("서버 여러 대의 스케줄러가 같은 주문을 동시에 만료시켜도 재고 복구는 한 번만 요청한다")
    void concurrentSchedulers_restoreOnce() {
        Long orderId = order(OrderStatus.CREATED);
        doAnswer(invocation -> { sleep(300); return null; }).when(productServiceAdapter).restoreStocks(any());

        CompletableFuture<?>[] servers = new CompletableFuture[3];
        for (int i = 0; i < servers.length; i++) {
            servers[i] = CompletableFuture.runAsync(() -> expireAllUnpaid(), command -> new Thread(command).start());
        }
        CompletableFuture.allOf(servers).join();

        verify(productServiceAdapter, times(1)).restoreStocks(argThat(request -> request.orderId().equals(orderId)));
        assertThat(statusOf(orderId)).isEqualTo(OrderStatus.CANCELLED);
    }

    @Test
    @DisplayName("한 주문의 만료가 실패해도 나머지는 처리하고, 실패한 주문은 다음 실행에서 처리한다. 결제된 주문은 건드리지 않는다")
    void failedExpire_isRetriedNextRun() {
        Long failing = order(OrderStatus.CREATED);
        Long other = order(OrderStatus.PAYMENT_ENTERED);
        Long paid = paidOrder();
        doThrow(new VitaQueueException(ErrorCode.EXTERNAL_SERVICE_UNAVAILABLE)).doNothing()
                .when(productServiceAdapter).restoreStocks(argThat(request -> request != null && request.orderId().equals(failing)));

        expireAllUnpaid();
        assertThat(statusOf(failing)).isEqualTo(OrderStatus.CREATED);
        assertThat(statusOf(other)).isEqualTo(OrderStatus.CANCELLED);

        expireAllUnpaid();
        assertThat(statusOf(failing)).isEqualTo(OrderStatus.CANCELLED);
        assertThat(statusOf(paid)).isEqualTo(OrderStatus.PAYMENT_SUCCESS);
    }

    @Test
    @DisplayName("결제에 실패한 주문은 기한 안에 다시 결제할 수 있고, 결제 전에는 직접 취소할 수도 있다")
    void failedPayment_canBeRetriedOrCancelled() {
        Long retried = order(OrderStatus.PAYMENT_ENTERED);
        Long cancelled = order(OrderStatus.PAYMENT_ENTERED);
        PAYMENT_FAILS.set(true);
        assertThatThrownBy(() -> paymentService.processPayment(retried, USER)).isInstanceOf(VitaQueueException.class);
        assertThat(statusOf(retried)).isEqualTo(OrderStatus.PAYMENT_ENTERED);

        PAYMENT_FAILS.set(false);
        paymentService.processPayment(retried, USER);
        assertThat(statusOf(retried)).isEqualTo(OrderStatus.PAYMENT_SUCCESS);

        orderCancelService.cancelOrder(cancelled, USER);
        assertThat(statusOf(cancelled)).isEqualTo(OrderStatus.CANCELLED);
    }

    private void expireAllUnpaid() {
        new UnpaidOrderScheduler(orderRepository, orderCancelService, Duration.ZERO).expireUnpaidOrders();
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    private Long paidOrder() {
        return order(OrderStatus.PAYMENT_SUCCESS);
    }

    private Long order(OrderStatus status) {
        OrderEntity order = orderRepository.save(OrderEntity.builder().userId(USER).totalPrice(BigDecimal.TEN)
                .status(status).build());
        orderProductRepository.saveAll(List.of(orderProduct(order, 1L), orderProduct(order, 2L)));
        return order.getId();
    }

    private static OrderProductEntity orderProduct(OrderEntity order, Long productId) {
        return OrderProductEntity.builder().order(order).userId(USER).productId(productId).quantity(1)
                .price(BigDecimal.ONE).status(OrderStatus.CREATED).build();
    }

    private OrderStatus statusOf(Long orderId) {
        return orderRepository.findById(orderId).orElseThrow().getStatus();
    }
}
