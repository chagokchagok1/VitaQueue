package com.example.orderservice.client;

import com.example.orderservice.dto.response.ApiResponse;
import com.example.orderservice.dto.response.ProductResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * product-service HTTP 호출 정의(Feign).
 * 서비스 코드에서 직접 쓰지 말고 {@link ProductServiceAdapter}를 거쳐 호출한다.
 * (Circuit Breaker·Retry는 어댑터에 적용되어 있다)
 */
@FeignClient(name = "product-service")
public interface ProductServiceClient {

    @GetMapping("/products/{productId}")
    ApiResponse<ProductResponse> getProduct(@PathVariable Long productId);

    @PostMapping("/internal/products/{productId}/decrease-stock")
    ApiResponse<String> decreaseStock(@PathVariable Long productId, @RequestParam Integer quantity);

    @PostMapping("/internal/products/{productId}/increase-stock")
    ApiResponse<String> increaseStock(@PathVariable Long productId, @RequestParam Integer quantity);
}
