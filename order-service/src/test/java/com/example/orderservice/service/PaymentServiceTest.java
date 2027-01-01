package com.example.orderservice.service;

import com.example.orderservice.exception.ErrorCode;
import com.example.orderservice.exception.VitaQueueException;
import com.example.orderservice.jpa.OrderEntity;
import com.example.orderservice.jpa.OrderRepository;
import com.example.orderservice.jpa.OrderStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PaymentServiceTest {

    OrderRepository orderRepository = mock(OrderRepository.class);
    PaymentService paymentService = new PaymentService(orderRepository, Duration.ofMinutes(5));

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

    @Test
    @DisplayName("결제 기한이 지난 주문은 아직 만료 처리되지 않았어도 결제할 수 없다")
    void processPayment_afterDeadline_rejected() {
        OrderEntity order = OrderEntity.builder().id(1L).userId(7L).status(OrderStatus.PAYMENT_ENTERED).build();
        ReflectionTestUtils.setField(order, "registeredAt", Timestamp.from(Instant.now().minus(Duration.ofMinutes(6))));
        when(orderRepository.findById(1L)).thenReturn(Optional.of(order));
        when(orderRepository.changeStatus(any(), any(), any(), any())).thenReturn(1);

        assertThatThrownBy(() -> paymentService.processPayment(1L, 7L))
                .isInstanceOfSatisfying(VitaQueueException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.PAYMENT_EXPIRED));
    }
}
