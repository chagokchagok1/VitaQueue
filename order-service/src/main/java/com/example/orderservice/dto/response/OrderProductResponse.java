package com.example.orderservice.dto.response;


import com.example.orderservice.jpa.OrderEntity;
import com.example.orderservice.jpa.OrderProductEntity;
import com.example.orderservice.jpa.OrderStatus;
import lombok.AllArgsConstructor;
import lombok.Getter;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;

@Getter
@AllArgsConstructor
public class OrderProductResponse {

    private Long id;
    private OrderStatus orderStatus;
    private String productName;
    private Integer quantity ;
    private BigDecimal price;
    private Instant paymentDeadline;   // 결제 전 주문에만 있다

    /** 상태는 주문의 것을 쓴다. 결제는 주문의 상태만 바꾸므로 주문 상품의 상태로는 결제 여부를 알 수 없다 */
    public static OrderProductResponse of(OrderEntity order, OrderProductEntity orderProduct, String name, Duration paymentTimeout) {
        return new OrderProductResponse(
                orderProduct.getId(),
                order.getStatus(),
                name,
                orderProduct.getQuantity(),
                orderProduct.getPrice(),
                OrderStatus.UNPAID.contains(order.getStatus()) ? order.paymentDeadline(paymentTimeout) : null
        );
    }
}
