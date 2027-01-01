package com.example.orderservice.dto.request;

import java.util.List;

/** product-service에 보내는, 한 주문의 재고 복구 요청. 같은 주문은 여러 번 보내도 한 번만 복구된다 */
public record StockRestoreRequest(Long orderId, List<Item> items) {

    public record Item(Long productId, Integer quantity) {
    }
}
