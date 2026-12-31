package com.example.productservice.dto.request;

/** 한 주문에 담긴 상품 하나의 재고 차감 요청 */
public record StockDecreaseRequest(Long productId, Integer quantity) {
}
