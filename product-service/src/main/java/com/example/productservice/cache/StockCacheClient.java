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

    /** Redis 재고 저장. 실패해도 다음 조회 때 DB에서 다시 채워지므로 포기한다(no-op). */
    @Retry(name = "redisSetRetry", fallbackMethod = "setStockFallback")
    @CircuitBreaker(name = "redisSetCircuit")
    public void setStock(Long productId, Integer stock) {
        redisService.setValues(STOCK_KEY_PREFIX + productId, String.valueOf(stock));
    }

    public void setStockFallback(Long productId, Integer stock, Throwable ex) {
        log.warn("Redis 재고 저장 실패 (productId={}, stock={}), 이유={}", productId, stock, ex.toString());
    }
}
