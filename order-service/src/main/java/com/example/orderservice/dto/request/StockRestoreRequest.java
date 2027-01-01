package com.example.orderservice.dto.request;

import com.example.orderservice.jpa.OrderProductEntity;

import java.util.List;

/** product-service에 보내는, 한 주문의 재고 복구 요청. 같은 주문은 여러 번 보내도 한 번만 복구된다 */
public record StockRestoreRequest(Long orderId, Long userId, List<Item> items) {

    public record Item(Long productId, Integer quantity) {
    }

    /** orderProducts는 한 주문의 상품 전체라 구매자가 모두 같다 */
    public static StockRestoreRequest of(Long orderId, List<OrderProductEntity> orderProducts) {
        return new StockRestoreRequest(orderId, orderProducts.get(0).getUserId(), orderProducts.stream()
                .map(orderProduct -> new Item(orderProduct.getProductId(), orderProduct.getQuantity()))
                .toList());
    }
}
