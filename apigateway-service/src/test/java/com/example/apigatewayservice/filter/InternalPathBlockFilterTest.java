package com.example.apigatewayservice.filter;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class InternalPathBlockFilterTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "/product-service/internal/products/1/decrease-stock",
            "/product-service//internal/products/1/decrease-stock",   // 빈 세그먼트 (실제로 우회됐던 경로)
            "/product-service/./internal/products/1/decrease-stock",
            "/product-service/x/../internal/products/1/decrease-stock",
            "/product-service/%69nternal/products/1/decrease-stock",  // 인코딩
            "/product-service/%2569nternal/products/1/decrease-stock", // 이중 인코딩
            "/product-service/internal;x=1/products/1/decrease-stock", // 경로 파라미터
            "/product-service/INTERNAL/products/1/decrease-stock",
            "/order-service/internal/orders",                         // 다른 사용자의 주문 조회
            "/order-service/actuator/env",
            "/product-service//actuator/prometheus",
    })
    @DisplayName("내부 API·actuator 경로는 변형해도 차단한다")
    void blocksInternalPaths(String path) {
        assertThat(InternalPathBlockFilter.isBlocked(path)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/product-service/products/1",
            "/order-service/orders/3/pay",
            "/user-service/login",
            "/product-service/products?cursorId=0",
    })
    @DisplayName("일반 API 경로는 통과시킨다")
    void allowsNormalPaths(String path) {
        assertThat(InternalPathBlockFilter.isBlocked(path)).isFalse();
    }
}
