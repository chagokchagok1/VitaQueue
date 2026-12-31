package com.example.orderservice.dto.request;

/** product-service에 보내는, 한 주문에 담긴 상품 하나의 재고 차감 요청 */
public record StockDecreaseRequest(Long productId, Integer quantity) {
}
