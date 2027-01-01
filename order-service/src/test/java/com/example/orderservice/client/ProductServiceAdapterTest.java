package com.example.orderservice.client;

import com.example.orderservice.dto.request.StockDecreaseRequest;
import com.example.orderservice.dto.request.StockRestoreRequest;
import com.example.orderservice.dto.response.ProductResponse;
import com.example.orderservice.exception.ErrorCode;
import com.example.orderservice.exception.VitaQueueException;
import feign.FeignException;
import feign.Request;
import feign.Response;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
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

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

/**
 * Resilience4j가 실제로 적용되는지 검증한다.
 * DB·Eureka 없이 어댑터 + AOP + Resilience4j 자동설정만 띄우고,
 * 설정값은 main의 application.yml(productService 인스턴스)을 그대로 쓴다.
 */
@SpringBootTest(classes = ProductServiceAdapterTest.TestConfig.class)
class ProductServiceAdapterTest {

    @ImportAutoConfiguration({AopAutoConfiguration.class,
            CircuitBreakerAutoConfiguration.class, RetryAutoConfiguration.class})
    @Import(ProductServiceAdapter.class)
    static class TestConfig {
    }

    private static final StockDecreaseRequest ONE_ITEM =
            new StockDecreaseRequest(7L, List.of(new StockDecreaseRequest.Item(1L, 1)));

    @MockBean
    ProductServiceClient productServiceClient;

    @Autowired
    ProductServiceAdapter adapter;

    @Autowired
    CircuitBreakerRegistry circuitBreakerRegistry;

    CircuitBreaker productCircuit;

    @BeforeEach
    void setUp() {
        productCircuit = circuitBreakerRegistry.circuitBreaker("productService");
        productCircuit.reset();
    }

    @Test
    @DisplayName("조회는 5xx 장애 시 최대 3번까지 호출한다 (Retry 적용)")
    void getProduct_retriesOnServerError() {
        when(productServiceClient.getProduct(anyLong())).thenThrow(serverError());

        assertThatThrownBy(() -> adapter.getProduct(1L)).isInstanceOf(FeignException.class);

        verify(productServiceClient, times(3)).getProduct(1L);
    }

    @Test
    @DisplayName("재고 부족 같은 비즈니스 예외는 재시도하지 않고 CB 실패로도 세지 않는다")
    void businessException_isNotRetriedNorRecorded() {
        when(productServiceClient.getProduct(anyLong()))
                .thenThrow(new VitaQueueException(ErrorCode.PRODUCT_NOT_FOUND));

        assertThatThrownBy(() -> adapter.getProduct(1L)).isInstanceOf(VitaQueueException.class);

        verify(productServiceClient, times(1)).getProduct(1L);
        assertThat(productCircuit.getMetrics().getNumberOfFailedCalls()).isZero();
    }

    @Test
    @DisplayName("재고 차감은 멱등하지 않아서 장애가 나도 재시도하지 않는다")
    void decreaseStocks_isNotRetried() {
        when(productServiceClient.decreaseStocks(any())).thenThrow(serverError());

        assertThatThrownBy(() -> adapter.decreaseStocks(ONE_ITEM)).isInstanceOf(FeignException.class);

        verify(productServiceClient, times(1)).decreaseStocks(ONE_ITEM);
    }

    @Test
    @DisplayName("재고 복구는 주문당 한 번만 반영되므로 장애가 나면 최대 3번까지 호출한다")
    void restoreStocks_isRetried() {
        StockRestoreRequest request = new StockRestoreRequest(1L, 7L, List.of(new StockRestoreRequest.Item(1L, 1)));
        when(productServiceClient.restoreStocks(request)).thenThrow(serverError());

        assertThatThrownBy(() -> adapter.restoreStocks(request)).isInstanceOf(FeignException.class);

        verify(productServiceClient, times(3)).restoreStocks(request);
    }

    @Test
    @DisplayName("실패가 쌓이면 CB가 OPEN되고, 이후에는 상품 서비스를 호출하지 않고 즉시 실패한다")
    void circuitOpens_andFailsFast() {
        when(productServiceClient.decreaseStocks(any())).thenThrow(serverError());

        // minimum-number-of-calls(5)만큼 실패시키면 실패율 100% → OPEN
        for (int i = 0; i < 5; i++) {
            assertThatThrownBy(() -> adapter.decreaseStocks(ONE_ITEM)).isInstanceOf(FeignException.class);
        }
        assertThat(productCircuit.getState()).isEqualTo(CircuitBreaker.State.OPEN);

        assertThatThrownBy(() -> adapter.decreaseStocks(ONE_ITEM)).isInstanceOf(CallNotPermittedException.class);
        verify(productServiceClient, times(5)).decreaseStocks(ONE_ITEM);   // 6번째는 호출되지 않음
    }

    @Test
    @DisplayName("Retry가 CB 바깥에 있어서 재시도 한 번 한 번이 CB 실패로 기록된다 (애스펙트 순서 검증)")
    void eachRetryAttempt_isRecordedByCircuitBreaker() {
        when(productServiceClient.getProduct(anyLong())).thenThrow(serverError());

        // 첫 호출: 3번 시도 → 실패 3건 기록
        assertThatThrownBy(() -> adapter.getProduct(1L)).isInstanceOf(FeignException.class);
        // 두 번째 호출: 4·5번째 실패에서 최소 호출 수(5)를 채워 OPEN → 3번째 시도는 CB가 막고, Retry도 멈춘다
        assertThatThrownBy(() -> adapter.getProduct(1L)).isInstanceOf(CallNotPermittedException.class);

        // CB가 바깥이었다면 호출 2번이 실패 2건으로만 기록돼 CLOSED였을 것
        assertThat(productCircuit.getState()).isEqualTo(CircuitBreaker.State.OPEN);
        verify(productServiceClient, times(5)).getProduct(1L);
    }

    @Test
    @DisplayName("주문 내역용 조회는 장애 시 재시도 후 빈 상품으로 대체된다 (fallback)")
    void getProductOrUnknown_fallsBackToEmptyProduct() {
        when(productServiceClient.getProduct(anyLong())).thenThrow(serverError());

        ProductResponse result = adapter.getProductOrUnknown(1L);

        assertThat(result.getName()).isNull();
        verify(productServiceClient, times(3)).getProduct(1L);
    }

    private static FeignException serverError() {
        Request request = Request.create(Request.HttpMethod.GET, "/products/1", Map.of(), null,
                StandardCharsets.UTF_8, null);
        Response response = Response.builder().status(500).reason("Internal Server Error")
                .request(request).headers(Map.of()).build();
        return FeignException.errorStatus("ProductServiceClient#getProduct", response);
    }
}
