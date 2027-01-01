package com.example.orderservice.scheduler;

import com.example.orderservice.jpa.OrderRepository;
import com.example.orderservice.jpa.OrderStatus;
import com.example.orderservice.service.OrderCancelService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * 결제 기한이 지난 미결제 주문을 취소하고 재고를 돌려놓는다.
 *
 * 조회는 후보를 찾는 용도이고, 실제 판정은 주문마다 조건부 UPDATE가 한다.
 * 그래서 조회한 뒤 결제된 주문은 건너뛰고, 서버 여러 대가 동시에 실행해도 재고는 한 번만 복구된다.
 */
@Component
@Slf4j
public class UnpaidOrderScheduler {

    private final OrderRepository orderRepository;
    private final OrderCancelService orderCancelService;
    private final Duration paymentTimeout;

    public UnpaidOrderScheduler(OrderRepository orderRepository, OrderCancelService orderCancelService,
                                @Value("${order.payment-timeout}") Duration paymentTimeout) {
        this.orderRepository = orderRepository;
        this.orderCancelService = orderCancelService;
        this.paymentTimeout = paymentTimeout;
    }

    @Scheduled(fixedDelayString = "${order.expire-interval}")
    public void expireUnpaidOrders() {
        Timestamp deadline = Timestamp.from(Instant.now().minus(paymentTimeout));
        List<Long> orderIds = orderRepository.findIdsByStatusInAndRegisteredAtBefore(OrderStatus.UNPAID, deadline);
        int expired = 0;
        for (Long orderId : orderIds) {
            try {
                if (orderCancelService.expireOrder(orderId)) {
                    expired++;
                }
            } catch (Exception e) {
                // 한 주문의 실패가 나머지를 막지 않게 한다. 상태가 롤백되므로 다음 실행에서 다시 시도한다
                log.warn("미결제 주문 만료 실패, 다음 실행에서 재시도합니다. orderId={}, 원인={}", orderId, e.toString());
            }
        }
        if (!orderIds.isEmpty()) {
            log.info("미결제 주문 만료: 대상 {}건 중 {}건 처리", orderIds.size(), expired);
        }
    }
}
