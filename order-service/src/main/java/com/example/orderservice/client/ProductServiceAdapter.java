package com.example.orderservice.client;

import com.example.orderservice.dto.request.StockDecreaseRequest;
import com.example.orderservice.dto.request.StockRestoreRequest;
import com.example.orderservice.dto.response.ProductResponse;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * product-service 호출 전용 어댑터.
 *
 * Resilience4j 애노테이션은 Spring AOP 프록시로 동작하므로
 * (1) public 메서드여야 하고 (2) 다른 빈에서 호출해야 적용된다.
 * 그래서 서비스 클래스 안의 private 메서드가 아니라, 별도 빈인 이 클래스에 둔다.
 *
 * Retry 적용 기준: 같은 요청을 여러 번 보내도 결과가 같은(멱등) 조회와 재고 복구에만 건다.
 * 재고 차감은 멱등하지 않아서 재시도하면 두 번 반영될 수 있으므로 Circuit Breaker만 건다.
 */
@Slf4j
@Component
public class ProductServiceAdapter {

    private static final String PRODUCT_SERVICE = "productService";

    private final ProductServiceClient productServiceClient;

    public ProductServiceAdapter(ProductServiceClient productServiceClient) {
        this.productServiceClient = productServiceClient;
    }

    /** 상품 조회 (주문 생성용). 실패하면 예외를 그대로 던진다. */
    @Retry(name = PRODUCT_SERVICE)
    @CircuitBreaker(name = PRODUCT_SERVICE)
    public ProductResponse getProduct(Long productId) {
        return productServiceClient.getProduct(productId).getResult();
    }

    /**
     * 상품 조회 (주문 내역 화면용). 상품 정보를 못 가져와도 주문 내역은 보여주도록 빈 상품으로 대체한다.
     * fallback은 바깥쪽인 Retry에만 둔다. 안쪽 CB에 두면 첫 실패에서 바로 fallback이 값을 돌려줘서 재시도가 일어나지 않는다.
     */
    @Retry(name = PRODUCT_SERVICE, fallbackMethod = "unknownProduct")
    @CircuitBreaker(name = PRODUCT_SERVICE)
    public ProductResponse getProductOrUnknown(Long productId) {
        return productServiceClient.getProduct(productId).getResult();
    }

    public ProductResponse unknownProduct(Long productId, Throwable ex) {
        log.warn("상품 정보 조회 실패로 빈 상품으로 대체: productId={}, cause={}", productId, ex.toString());
        return new ProductResponse();
    }

    /** 한 주문의 재고 차감. 전부 차감되거나 전부 거절된다. 멱등하지 않으므로 Retry 없이 CB만 적용한다. */
    @CircuitBreaker(name = PRODUCT_SERVICE)
    public void decreaseStocks(List<StockDecreaseRequest> requests) {
        productServiceClient.decreaseStocks(requests);
    }

    /** 재고 복구. 같은 주문은 한 번만 복구되므로(멱등) 일시적인 장애는 다시 시도한다. */
    @Retry(name = PRODUCT_SERVICE)
    @CircuitBreaker(name = PRODUCT_SERVICE)
    public void restoreStocks(StockRestoreRequest request) {
        productServiceClient.restoreStocks(request);
    }
}
