package com.example.orderservice.service;

import com.example.orderservice.client.ProductServiceAdapter;
import com.example.orderservice.dto.response.OrderProductResponse;
import com.example.orderservice.dto.response.ProductResponse;
import com.example.orderservice.jpa.*;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class OrderReadServiceTest {

    private static final Instant ORDERED_AT = Instant.parse("2027-01-01T10:00:00Z");

    OrderRepository orderRepository = mock(OrderRepository.class);
    OrderProductRepository orderProductRepository = mock(OrderProductRepository.class);
    ProductServiceAdapter productServiceAdapter = mock(ProductServiceAdapter.class);
    OrderReadService orderReadService =
            new OrderReadService(orderRepository, orderProductRepository, productServiceAdapter, Duration.ofMinutes(5));

    @Test
    @DisplayName("결제 전 주문은 상세와 목록 모두 결제 기한을 보여준다")
    void unpaidOrder_hasDeadline() {
        givenOrder(OrderStatus.PAYMENT_ENTERED);

        for (List<OrderProductResponse> orders : List.of(orderReadService.getOrder(1L, 7L), orderReadService.getOrdersByUserId(7L))) {
            assertThat(orders.get(0).getOrderStatus()).isEqualTo(OrderStatus.PAYMENT_ENTERED);
            assertThat(orders.get(0).getPaymentDeadline()).isEqualTo(ORDERED_AT.plus(Duration.ofMinutes(5)));
        }
    }

    @Test
    @DisplayName("결제한 주문은 결제 완료로 보이고 결제 기한이 없다")
    void paidOrder_showsPaidWithoutDeadline() {
        givenOrder(OrderStatus.PAYMENT_SUCCESS);

        for (List<OrderProductResponse> orders : List.of(orderReadService.getOrder(1L, 7L), orderReadService.getOrdersByUserId(7L))) {
            assertThat(orders.get(0).getOrderStatus()).isEqualTo(OrderStatus.PAYMENT_SUCCESS);
            assertThat(orders.get(0).getPaymentDeadline()).isNull();
        }
    }

    private void givenOrder(OrderStatus status) {
        OrderEntity order = OrderEntity.builder().id(1L).userId(7L).status(status).build();
        ReflectionTestUtils.setField(order, "registeredAt", Timestamp.from(ORDERED_AT));
        // 주문 상품의 상태는 결제해도 바뀌지 않는다
        OrderProductEntity orderProduct = OrderProductEntity.builder().id(1L).order(order).userId(7L).productId(1L)
                .quantity(1).price(BigDecimal.TEN).status(OrderStatus.CREATED).build();
        when(orderRepository.findById(1L)).thenReturn(Optional.of(order));
        when(orderRepository.findByUserId(7L)).thenReturn(List.of(order));
        when(orderProductRepository.findByOrderId(1L)).thenReturn(List.of(orderProduct));
        when(productServiceAdapter.getProductOrUnknown(any()))
                .thenReturn(new ProductResponse(1L, "상품", 1L, BigDecimal.TEN, "설명", 10, true));
    }
}
