package com.example.productservice.cache;

import com.example.productservice.service.RedisService;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Redis 재고 캐시 조회·저장 전용 빈.
 *
 * 예전에는 StockService·ProductReadService 안의 private 메서드에 @Retry/@CircuitBreaker가 붙어 있어
 * Spring AOP 프록시가 개입하지 못했다(애노테이션 무시). 별도 빈의 public 메서드로 옮겨야 적용된다.
 *
 * fallback은 바깥쪽인 Retry에만 둔다. 안쪽 CB에도 두면 첫 실패에서 fallback이 값을 돌려줘 재시도가 일어나지 않는다.
 */
@Slf4j
@Component
public class StockCacheClient {

    private static final String STOCK_KEY_PREFIX = "product-Stock:";
    private static final String LIMIT_KEY_PREFIX = "purchase-limit:";

    private final RedisService redisService;

    public StockCacheClient(RedisService redisService) {
        this.redisService = redisService;
    }

    /** Redis 재고 조회. Redis 장애 시 null을 돌려줘 호출 측이 DB로 대체하게 한다. */
    @Retry(name = "redisGetRetry", fallbackMethod = "getStockFallback")
    @CircuitBreaker(name = "redisGetCircuit")
    public Integer getStock(Long productId) {
        return redisService.getValue(STOCK_KEY_PREFIX + productId);
    }

    public Integer getStockFallback(Long productId, Throwable ex) {
        log.warn("Redis 재고 조회 실패, DB로 대체 (productId={}), 이유={}", productId, ex.toString());
        return null;
    }

    /**
     * 재고 키가 없을 때만 초기값을 넣는다(SET NX).
     * 이미 키가 있으면 그 값이 주문으로 차감된 최신 재고이므로 절대 덮어쓰지 않는다.
     * 실패하면 false를 돌려주고, 키는 다음 조회·주문 때 DB 값으로 다시 채워진다.
     */
    @Retry(name = "redisSetRetry", fallbackMethod = "initStockIfAbsentFallback")
    @CircuitBreaker(name = "redisSetCircuit")
    public boolean initStockIfAbsent(Long productId, Integer stock) {
        return redisService.setIfAbsent(STOCK_KEY_PREFIX + productId, String.valueOf(stock));
    }

    public boolean initStockIfAbsentFallback(Long productId, Integer stock, Throwable ex) {
        log.warn("Redis 재고 초기화 실패 (productId={}, stock={}), 이유={}", productId, stock, ex.toString());
        return false;
    }

    /** 1인당 구매 제한 키가 없을 때만 DB 값으로 채운다. 이미 있는 값은 관리자가 바꾼 최신 값일 수 있어 덮어쓰지 않는다. */
    @Retry(name = "redisSetRetry", fallbackMethod = "initPurchaseLimitIfAbsentFallback")
    @CircuitBreaker(name = "redisSetCircuit")
    public boolean initPurchaseLimitIfAbsent(Long productId, int limit) {
        return redisService.setIfAbsent(LIMIT_KEY_PREFIX + productId, String.valueOf(limit));
    }

    public boolean initPurchaseLimitIfAbsentFallback(Long productId, int limit, Throwable ex) {
        log.warn("Redis 구매 제한 초기화 실패 (productId={}, limit={}), 이유={}", productId, limit, ex.toString());
        return false;
    }

    /**
     * 관리자가 바꾼 1인당 구매 제한을 반영한다.
     * 실패를 숨기면 DB에는 바뀐 값이, 판매에는 옛 값이 쓰인다. 그래서 fallback 없이 예외를 던져 다시 시도하게 한다.
     */
    @Retry(name = "redisSetRetry")
    @CircuitBreaker(name = "redisSetCircuit")
    public void updatePurchaseLimit(Long productId, int limit) {
        redisService.setValues(LIMIT_KEY_PREFIX + productId, String.valueOf(limit));
    }
}
