package com.example.orderservice.dto.request;

import java.util.List;

/** product-service에 보내는, 한 주문의 재고 차감 요청. 1인당 구매 제한을 확인하도록 구매자도 함께 보낸다 */
public record StockDecreaseRequest(Long userId, List<Item> items) {

    public record Item(Long productId, Integer quantity) {
    }
}
