package com.example.orderservice.dto.response;

import java.time.Instant;

/** 주문 결과. paymentDeadline까지 결제하지 않으면 주문이 만료된다 */
public record OrderCreateResponse(Long orderId, Instant paymentDeadline) {
}
