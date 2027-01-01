package com.example.productservice.service;

import com.example.productservice.cache.StockCacheClient;
import com.example.productservice.dto.request.StockDecreaseRequest;
import com.example.productservice.dto.request.StockRequest;
import com.example.productservice.dto.request.StockRestoreRequest;
import com.example.productservice.exception.ErrorCode;
import com.example.productservice.exception.VitaQueueException;
import com.example.productservice.jpa.ProductEntity;
import com.example.productservice.jpa.ProductRepository;
import com.example.productservice.jpa.ProductStockEntity;
import com.example.productservice.jpa.ProductStockRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Service
@Slf4j
public class StockService {

    ProductRepository productRepository;
    ProductStockRepository productStockRepository;
    RedisService redisService;
    StockCacheClient stockCacheClient;

    private static final String STOCK_DATA_PREFIX = "product-Stock:";
    private static final String PURCHASE_LIMIT_PREFIX = "purchase-limit:";
    private static final String PURCHASED_PREFIX = "purchased:";
    // Lua 스크립트 반환 코드 (resources/scripts/stock-*.lua)
    private static final long NOT_ENOUGH = -1L;
    private static final long KEY_NOT_FOUND = -2L;
    private static final long LIMIT_EXCEEDED = -3L;
    private static final long ALREADY_RESTORED = 1L;

    // DB 반영 작업이 product-Stock:*를 모두 상품 재고로 읽으므로 복구 기록은 다른 접두사를 쓴다
    private static final String RESTORE_RECORD_PREFIX = "stock-restored:";
    // 같은 복구 요청이 다시 올 수 있는 기간보다 길어야 한다. 먼저 지워지면 중복 복구된다
    private static final Duration RESTORE_RECORD_TTL = Duration.ofDays(35);

    // 오픈이 확인된 상품. 한 번 열린 상품은 다시 닫히지 않으므로 다음 차감부터 DB 조회를 건너뛴다.
    // 오픈 시각을 수정하는 기능을 만든다면 이미 열린 상품의 수정은 막아야 한다
    private final Set<Long> openedProductIds = ConcurrentHashMap.newKeySet();

    private final RedisScript<Long> stockDecreaseAllScript;
    private final RedisScript<Long> stockRestoreScript;

    public StockService(ProductRepository productRepository,
                        ProductStockRepository productStockRepository,
                        RedisService redisService,
                        StockCacheClient stockCacheClient,
                        RedisScript<Long> stockDecreaseAllScript,
                        RedisScript<Long> stockRestoreScript) {
        this.stockDecreaseAllScript = stockDecreaseAllScript;
        this.stockRestoreScript = stockRestoreScript;
        this.productRepository = productRepository;
        this.productStockRepository = productStockRepository;
        this.redisService = redisService;
        this.stockCacheClient = stockCacheClient;
    }

    /**
     * 상품 재고 확인. Redis 값이 기준이고, 키가 없을 때만 DB 값으로 채운다.
     *
     * 예전에는 조회할 때마다 GET한 값을 다시 SET했다. GET과 SET 사이에 주문이 재고를 차감하면
     * 그 차감이 옛 값으로 덮여 사라지고(lost update), 그만큼 더 팔리는 초과 판매가 생겼다.
     * 지금은 키가 없을 때만 SET NX로 채우므로 이미 차감된 값을 덮어쓰지 않는다.
     */
    public Integer getProductStockByProductId(Long productId) {
        Integer stock = stockCacheClient.getStock(productId);
        if (stock != null) return stock;

        ProductStockEntity stockEntity = productStockRepository.findByProductId(productId)
                .orElseThrow(() -> new VitaQueueException(ErrorCode.PRODUCT_STOCK_NOT_FOUND));
        if (stockCacheClient.initStockIfAbsent(productId, stockEntity.getStock())) {
            return stockEntity.getStock();
        }
        // 다른 요청이 먼저 채웠거나 Redis 장애: Redis 값을 다시 읽고, 그래도 없으면 DB 값을 보여준다
        Integer current = stockCacheClient.getStock(productId);
        return current != null ? current : stockEntity.getStock();
    }

    // 재고 저장
    @Transactional
    public void saveProductStock(StockRequest stockRequest) {
        ProductStockEntity productStockEntity = productStockRepository.findByProductId(stockRequest.getProductId()).orElse(null);
        if (productStockEntity == null) throw new VitaQueueException(ErrorCode.PRODUCT_STOCK_NOT_FOUND);
        productStockEntity.setProductId(stockRequest.getProductId());
        productStockEntity.setStock(stockRequest.getStock());
    }

    /**
     * 한 주문에 담긴 여러 상품의 재고를 전부 차감하거나, 하나라도 부족하면 전부 그대로 둔다.
     *
     * 상품마다 따로 차감하면 뒤 상품이 품절일 때 앞 상품의 차감만 남는다.
     * 주문 DB의 롤백은 Redis까지 되돌리지 못하므로, 일부만 차감된 상태가 아예 생기지 않게 한다.
     *
     * 1인당 구매 제한도 같은 스크립트에서 확인한다. 산 수량을 먼저 조회해 판단하면 동시에 온 요청이 모두 통과한다.
     */
    public void decreaseStocks(Long userId, List<StockDecreaseRequest.Item> items) {
        validateUser(userId);
        // 같은 상품이 두 번 담기면 수량을 합친다. 따로 비교하면 각각은 재고 이하라 통과하고 합계는 재고를 넘을 수 있다
        Map<Long, Integer> quantities = new TreeMap<>();
        for (StockDecreaseRequest.Item item : items) {
            validateDecreaseQuantity(item.quantity());   // 합치기 전에 검사해야 음수가 다른 수량에 묻히지 않는다
            quantities.merge(item.productId(), item.quantity(), Math::addExact);
        }
        if (quantities.isEmpty()) return;
        validateOpen(quantities.keySet());

        List<String> keys = new ArrayList<>();
        quantities.keySet().forEach(id -> keys.addAll(
                List.of(STOCK_DATA_PREFIX + id, PURCHASE_LIMIT_PREFIX + id, PURCHASED_PREFIX + id)));
        String[] args = scriptArgs(quantities, userId);
        checkDecreaseResult(runWithStockLoad(quantities.keySet(),
                () -> redisService.executeScript(stockDecreaseAllScript, keys, args)));
    }

    /**
     * 오픈 시각 확인. 모든 재고 차감이 거치는 이곳에서 최종 판단한다.
     * 재고와 달리 한 번 지난 오픈 시각은 다시 미래가 되지 않으므로, 차감과 묶지 않고 앞에서 확인해도 된다.
     */
    private void validateOpen(Set<Long> productIds) {
        Set<Long> unknownIds = productIds.stream()
                .filter(id -> !openedProductIds.contains(id)).collect(Collectors.toSet());
        if (unknownIds.isEmpty()) return;

        List<ProductEntity> products = productRepository.findAllById(unknownIds);
        if (products.size() != unknownIds.size()) throw new VitaQueueException(ErrorCode.PRODUCT_NOT_FOUND);
        Instant now = Instant.now();
        if (!products.stream().allMatch(product -> product.isOpenAt(now))) {
            throw new VitaQueueException(ErrorCode.SALE_NOT_OPEN);
        }
        openedProductIds.addAll(unknownIds);
    }

    private static void validateUser(Long userId) {
        if (userId == null) throw new VitaQueueException(ErrorCode.INVALID_REQUEST_BODY, "구매자 정보가 필요합니다.");
    }

    private void validateDecreaseQuantity(Integer quantity) {
        if (quantity == null || quantity <= 0) {
            // 음수를 허용하면 DECRBY가 오히려 재고를 늘린다
            throw new VitaQueueException(ErrorCode.STOCK_DECREASE_NEGATIVE, "재고 차감 수량은 1 이상이어야 합니다.");
        }
    }

    private void checkDecreaseResult(long result) {
        if (result == KEY_NOT_FOUND) {
            throw new VitaQueueException(ErrorCode.PRODUCT_STOCK_NOT_FOUND, "현재 재고 정보가 없습니다.");
        }
        if (result == NOT_ENOUGH) {
            throw new VitaQueueException(ErrorCode.STOCK_NOT_ENOUGH, "재고 부족");
        }
        if (result == LIMIT_EXCEEDED) {
            throw new VitaQueueException(ErrorCode.PURCHASE_LIMIT_EXCEEDED);
        }
    }

    /**
     * 한 주문의 재고와 구매자의 산 수량 복구 (주문 취소·만료·반품). 같은 주문으로 몇 번을 요청해도 한 번만 복구된다.
     *
     * 복구한 뒤 응답이 유실되거나 주문 DB가 롤백되면 같은 요청이 다시 온다. 주문 DB에는 복구했다는 흔적이 없으므로
     * 재고가 있는 Redis에 주문별 복구 기록을 남기고, 확인·복구·기록을 Lua 하나로 처리한다.
     * 재고 키가 없는 상품이 있으면 아무 상품도 복구하지 않아, 일부만 복구된 상태가 생기지 않는다.
     */
    public void restoreStocks(Long orderId, Long userId, List<StockRestoreRequest.Item> items) {
        validateUser(userId);
        Map<Long, Integer> quantities = new TreeMap<>();
        for (StockRestoreRequest.Item item : items) {
            if (item.quantity() == null || item.quantity() <= 0) {
                throw new VitaQueueException(ErrorCode.STOCK_INCREASE_NEGATIVE, "재고 복구 수량은 1 이상이어야 합니다.");
            }
            quantities.merge(item.productId(), item.quantity(), Math::addExact);
        }
        if (quantities.isEmpty()) return;

        List<String> keys = new ArrayList<>();
        quantities.keySet().forEach(id -> keys.addAll(List.of(STOCK_DATA_PREFIX + id, PURCHASED_PREFIX + id)));
        keys.add(RESTORE_RECORD_PREFIX + orderId);
        String[] args = scriptArgs(quantities, userId, RESTORE_RECORD_TTL.toSeconds());
        long result = runWithStockLoad(quantities.keySet(), () -> redisService.executeScript(stockRestoreScript, keys, args));
        if (result == KEY_NOT_FOUND) {
            throw new VitaQueueException(ErrorCode.PRODUCT_STOCK_NOT_FOUND, "현재 재고 정보가 없습니다.");
        }
        if (result == ALREADY_RESTORED) log.info("이미 재고를 복구한 주문이라 건너뜀: orderId={}", orderId);
    }

    /** 재고나 구매 제한 키가 없으면 DB 값으로 채우고(SET NX) 한 번만 다시 실행한다. DB에도 재고가 없으면 PRODUCT_STOCK_NOT_FOUND */
    private long runWithStockLoad(Set<Long> productIds, Supplier<Long> script) {
        Long result = script.get();
        if (result != null && result == KEY_NOT_FOUND) {
            productIds.forEach(this::getProductStockByProductId);
            productRepository.findAllById(productIds).forEach(product ->
                    stockCacheClient.initPurchaseLimitIfAbsent(product.getId(), product.effectivePurchaseLimit()));
            result = script.get();
        }
        return result == null ? KEY_NOT_FOUND : result;
    }

    /** 스크립트 인자: 상품 순서대로 수량, 그 뒤에 구매자 ID 등 나머지 값 */
    private static String[] scriptArgs(Map<Long, Integer> quantities, Long... rest) {
        return Stream.concat(quantities.values().stream(), Arrays.stream(rest)).map(String::valueOf).toArray(String[]::new);
    }

    // Redis 데이터를 주기적으로 DB에 반영
    // 비동기 통신 오류시 fallback용도로만 활용할 것
    @Scheduled(cron = "0 */1 * * * ?")
    @Transactional
    public void syncRedisToDatabase() {
        List<String> keys = redisService.scanKeys(STOCK_DATA_PREFIX + "*");

        for (String key : keys) {
            Long productId = Long.valueOf(key.substring(STOCK_DATA_PREFIX.length()));
            Integer stock = redisService.getValue(key);
            if (stock == null) continue;   // SCAN 이후 삭제된 키

            ProductStockEntity stockEntity = productStockRepository.findByProductIdWithLock(productId);
            if (stockEntity == null) {
                log.warn("Redis에만 있는 재고 키 건너뜀: {}", key);
                continue;
            }
            stockEntity.setStock(stock);
        }

        productStockRepository.flush();
    }

}
