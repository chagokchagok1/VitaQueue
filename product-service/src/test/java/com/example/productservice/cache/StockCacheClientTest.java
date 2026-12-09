package com.example.productservice.cache;

import com.example.productservice.service.RedisService;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.springboot3.circuitbreaker.autoconfigure.CircuitBreakerAutoConfiguration;
import io.github.resilience4j.springboot3.retry.autoconfigure.RetryAutoConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.aop.AopAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.RedisConnectionFailureException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/** Redis 재고 캐시 호출에 Retry·Circuit Breaker·fallback이 실제로 적용되는지 검증한다. */
@SpringBootTest(classes = StockCacheClientTest.TestConfig.class)
class StockCacheClientTest {

    @ImportAutoConfiguration({AopAutoConfiguration.class,
            CircuitBreakerAutoConfiguration.class, RetryAutoConfiguration.class})
    @Import(StockCacheClient.class)
    static class TestConfig {
    }

    @MockBean
    RedisService redisService;

    @Autowired
    StockCacheClient stockCacheClient;

    @Autowired
    CircuitBreakerRegistry circuitBreakerRegistry;

    CircuitBreaker getCircuit;

    @BeforeEach
    void setUp() {
        getCircuit = circuitBreakerRegistry.circuitBreaker("redisGetCircuit");
        getCircuit.reset();
    }

    @Test
    @DisplayName("Redis 연결 실패 시 3번 시도한 뒤 null을 돌려준다(호출 측이 DB로 대체)")
    void getStock_retriesThenFallsBackToNull() {
        when(redisService.getValue(anyString())).thenThrow(new RedisConnectionFailureException("down"));

        Integer stock = stockCacheClient.getStock(1L);

        assertThat(stock).isNull();
        verify(redisService, times(3)).getValue("product-Stock:1");
    }

    @Test
    @DisplayName("장애가 계속되면 CB가 OPEN되고, 이후에는 Redis를 부르지 않고 바로 null을 돌려준다")
    void getStock_circuitOpens() {
        when(redisService.getValue(anyString())).thenThrow(new RedisConnectionFailureException("down"));

        // minimum-number-of-calls(8)를 넘길 때까지 실패시킨다. 한 번 호출에 3번 시도하므로 3번 호출 = 9번 실패
        for (int i = 0; i < 3; i++) stockCacheClient.getStock(1L);
        assertThat(getCircuit.getState()).isEqualTo(CircuitBreaker.State.OPEN);

        clearInvocations(redisService);
        assertThat(stockCacheClient.getStock(1L)).isNull();
        verify(redisService, never()).getValue(anyString());
    }

    @Test
    @DisplayName("정상일 때는 Redis 값을 그대로 돌려준다")
    void getStock_success() {
        when(redisService.getValue("product-Stock:1")).thenReturn(7);

        assertThat(stockCacheClient.getStock(1L)).isEqualTo(7);
    }
}
