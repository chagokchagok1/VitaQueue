package com.example.orderservice.service;

import com.example.orderservice.exception.ErrorCode;
import com.example.orderservice.exception.VitaQueueException;
import com.example.orderservice.jpa.OrderEntity;
import com.example.orderservice.jpa.OrderRepository;
import com.example.orderservice.jpa.OrderStatus;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 결제 진입·결제 시도.
 *
 * 20% 실패는 "고객 사정(카드 한도 초과 등)"으로 인한 실패로 보고, 결제사 장애 같은
 * 시스템 장애는 없다고 가정한다. 고객 사정 실패는 장애가 아니므로 Circuit Breaker로 집계하거나
 * Retry로 다시 시도하면 안 된다(재시도하면 실패율 20%가 0.8%로 바뀌어 시나리오가 깨진다).
 * 그래서 이 클래스에는 Resilience4j를 적용하지 않는다.
 *
 * 실패 시 재고 회수·상태 처리는 주문 흐름 개선(PR 4)에서 다룬다.
 */
@Service
@Slf4j
public class PaymentService {

    private static final double SIMULATED_FAILURE_RATE = 0.2;

    private final OrderRepository orderRepository;

    public PaymentService(OrderRepository orderRepository) {
        this.orderRepository = orderRepository;
    }

    // 1) 결제 진입
    @Transactional
    public String enterPayment(Long orderId, Long userId) {
        OrderEntity order = getOwnedOrder(orderId, userId);
        if (order.getStatus() != OrderStatus.CREATED) {
            throw new VitaQueueException(ErrorCode.INVALID_ORDER_FOR_PAYMENT, "결제를 위한 주문 상태가 아닙니다.");
        }
        // 외부 API 호출 시뮬레이션
        if (simulateFailure()) {
            throw new VitaQueueException(ErrorCode.PAYMENT_FAILED, "결제 진입 시뮬레이션 실패");
        }
        order.updateStatus(OrderStatus.PAYMENT_ENTERED);
        return "checkoutUrl-for-" + orderId;
    }

    // 2) 결제 시도
    @Transactional
    public String processPayment(Long orderId, Long userId) {
        OrderEntity order = getOwnedOrder(orderId, userId);
        if (order.getStatus() != OrderStatus.PAYMENT_ENTERED) {
            throw new VitaQueueException(ErrorCode.INVALID_ORDER_FOR_PAYMENT, "결제를 위한 주문 상태가 아닙니다.");
        }
        // 고객 사정에 의한 결제 실패 시뮬레이션 (실제 PG 승인 로직이 들어갈 위치)
        if (simulateFailure()) {
            throw new VitaQueueException(ErrorCode.PAYMENT_FAILED, "결제 시도 시뮬레이션 실패");
        }
        order.updateStatus(OrderStatus.PAYMENT_SUCCESS);
        return "결제가 완료되었습니다.";
    }

    private boolean simulateFailure() {
        return Math.random() < SIMULATED_FAILURE_RATE;
    }

    /** 본인 주문만 결제할 수 있다 (예전에는 주문 번호만 알면 다른 사용자의 주문도 결제 진입·결제가 가능했다) */
    private OrderEntity getOwnedOrder(Long orderId, Long userId) {
        OrderEntity order = orderRepository.findById(orderId)
                .orElseThrow(() -> new VitaQueueException(ErrorCode.ORDER_NOT_FOUND,
                        "해당 주문이 존재하지 않습니다."));
        if (!order.getUserId().equals(userId)) {
            throw new VitaQueueException(ErrorCode.INVALID_PERMISSION, "해당 주문에 대한 권한이 없습니다.");
        }
        return order;
    }
}
