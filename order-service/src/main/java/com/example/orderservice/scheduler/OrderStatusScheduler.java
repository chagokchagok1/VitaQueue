package com.example.orderservice.scheduler;

import com.example.orderservice.jpa.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
@Slf4j
@Component
@Configuration
@EnableScheduling
@RequiredArgsConstructor
public class OrderStatusScheduler {
    private final OrderRepository orderRepository;
    private final OrderProductRepository orderProductRepository;
    /**
     * 매일 자정에 실행하여 주문 상태를 업데이트
     */
    @Scheduled(cron = "0 0 0 * * ?") // 매일 자정 실행
    public void updateOrderStatuses() {
        Timestamp now = Timestamp.from(Instant.now());
        Timestamp yesterday = Timestamp.from(now.toInstant().minus(1, ChronoUnit.DAYS));
        // D+1: PAYMENT_SUCCESS -> DELIVERY
        changeStatuses(OrderStatus.PAYMENT_SUCCESS, OrderStatus.DELIVERY, now, now);
        // D+2: DELIVERY -> DELIVERED
        changeStatuses(OrderStatus.DELIVERY, OrderStatus.DELIVERED, yesterday, now);
    }

    // 조회한 뒤 사용자가 취소했을 수 있으므로, 저장할 때 상태를 다시 확인하며 한 건씩 바꾼다
    private void changeStatuses(OrderStatus from, OrderStatus to, Timestamp registeredBefore, Timestamp now) {
        orderRepository.findAllByStatusAndRegisteredAtBefore(from, registeredBefore)
                .forEach(order -> orderRepository.changeStatus(order.getId(), List.of(from), to, now));
        orderProductRepository.findAllByStatusAndRegisteredAtBefore(from, registeredBefore)
                .forEach(orderProduct -> orderProductRepository.changeStatus(orderProduct.getId(), from, to, now));
    }
}
