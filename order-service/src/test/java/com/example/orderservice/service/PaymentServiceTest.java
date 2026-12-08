package com.example.orderservice.service;

import com.example.orderservice.exception.ErrorCode;
import com.example.orderservice.exception.VitaQueueException;
import com.example.orderservice.jpa.OrderEntity;
import com.example.orderservice.jpa.OrderRepository;
import com.example.orderservice.jpa.OrderStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PaymentServiceTest {

    OrderRepository orderRepository = mock(OrderRepository.class);
    PaymentService paymentService = new PaymentService(orderRepository);

    @Test
    @DisplayName("다른 사용자의 주문은 결제 진입할 수 없다")
    void enterPayment_otherUsersOrder_forbidden() {
        OrderEntity order = OrderEntity.builder().id(1L).userId(7L).status(OrderStatus.CREATED).build();
        when(orderRepository.findById(1L)).thenReturn(Optional.of(order));

        assertThatThrownBy(() -> paymentService.enterPayment(1L, 8L))
                .isInstanceOfSatisfying(VitaQueueException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INVALID_PERMISSION));
        assertThat(order.getStatus()).isEqualTo(OrderStatus.CREATED);
    }

    @Test
    @DisplayName("다른 사용자의 주문은 결제할 수 없다")
    void processPayment_otherUsersOrder_forbidden() {
        OrderEntity order = OrderEntity.builder().id(1L).userId(7L).status(OrderStatus.PAYMENT_ENTERED).build();
        when(orderRepository.findById(1L)).thenReturn(Optional.of(order));

        assertThatThrownBy(() -> paymentService.processPayment(1L, 8L))
                .isInstanceOfSatisfying(VitaQueueException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INVALID_PERMISSION));
        assertThat(order.getStatus()).isEqualTo(OrderStatus.PAYMENT_ENTERED);
    }
}
