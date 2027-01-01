package com.example.productservice.dto.request;

import java.util.List;

/** 한 주문의 재고 차감 요청. 1인당 구매 제한을 확인하려면 누가 사는지 알아야 한다 */
public record StockDecreaseRequest(Long userId, List<Item> items) {

    public record Item(Long productId, Integer quantity) {
    }
}
