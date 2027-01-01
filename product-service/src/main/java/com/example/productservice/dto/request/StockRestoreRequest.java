package com.example.productservice.dto.request;

import java.util.List;

/** 한 주문의 재고 복구 요청. 같은 주문은 여러 번 요청해도 한 번만 복구된다 */
public record StockRestoreRequest(Long orderId, Long userId, List<Item> items) {

    public record Item(Long productId, Integer quantity) {
    }
}
