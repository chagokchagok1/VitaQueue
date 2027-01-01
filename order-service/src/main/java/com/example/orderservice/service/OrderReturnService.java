package com.example.orderservice.service;

import com.example.orderservice.client.ProductServiceAdapter;
import com.example.orderservice.dto.request.StockRestoreRequest;
import com.example.orderservice.exception.ErrorCode;
import com.example.orderservice.exception.VitaQueueException;
import com.example.orderservice.jpa.*;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;

@Service
@Slf4j
public class OrderReturnService {

    private final OrderRepository orderRepository;
    private final OrderProductRepository orderProductRepository;
    private final ProductServiceAdapter productServiceAdapter;

    public OrderReturnService(OrderRepository orderRepository,
                              OrderProductRepository orderProductRepository,
                              ProductServiceAdapter productServiceAdapter) {
        this.orderRepository = orderRepository;
        this.orderProductRepository = orderProductRepository;
        this.productServiceAdapter = productServiceAdapter;
    }

    @Transactional
    public void returnOrder(Long orderId, Long userId) {
        // 주문 ID로 주문 정보 조회
        OrderEntity order = getOrderInfo(orderId);

        // 주문에 대한 권한 확인
        if (!order.getUserId().equals(userId)) {
            throw new VitaQueueException(ErrorCode.INVALID_PERMISSION, "해당 주문에 대한 권한이 없습니다.");
        }

        // 주문 상태 확인 (빠른 거절용. 최종 판정은 아래 changeStatus가 한다)
        if (order.getStatus() != OrderStatus.DELIVERED) {
            throw new VitaQueueException(ErrorCode.INVALID_ORDER_STATE, "배송 완료 상태인 주문만 반품할 수 있습니다.");
        }

        // 반품 가능 기간 확인
        if (!withinReturnPeriod(order.getRegisteredAt())) {
            throw new VitaQueueException(ErrorCode.RETURN_PERIOD_EXPIRED, "반품 가능 기간이 지났습니다.");
        }

        // 배송 완료일 때만 반품으로 바꾼다 (동시에 요청해도 한 건만 통과)
        int changed = orderRepository.changeStatus(orderId, List.of(OrderStatus.DELIVERED), OrderStatus.RETURN_REQUESTED, Timestamp.from(Instant.now()));
        if (changed == 0) {
            throw new VitaQueueException(ErrorCode.INVALID_ORDER_STATE, "배송 완료 상태인 주문만 반품할 수 있습니다.");
        }

        // 상품 상태 변경까지 DB에 먼저 반영하고, 되돌릴 수 없는 재고 복구는 마지막에 한 번만 요청한다
        List<OrderProductEntity> orderProducts = orderProductRepository.findByOrderId(orderId);
        orderProducts.forEach(orderProduct -> orderProduct.updateStatus(OrderStatus.RETURNED));
        orderProductRepository.flush();
        productServiceAdapter.restoreStocks(new StockRestoreRequest(orderId, orderProducts.stream()
                .map(orderProduct -> new StockRestoreRequest.Item(orderProduct.getProductId(), orderProduct.getQuantity()))
                .toList()));
    }

    private OrderEntity getOrderInfo(Long orderId) {
        OrderEntity order = orderRepository.findById(orderId).orElse(null);
        if (order == null) throw new VitaQueueException(ErrorCode.ORDER_NOT_FOUND, "해당 주문이 존재하지 않습니다.");
        return order;
    }

    private boolean withinReturnPeriod(Timestamp registeredAt) {
        return registeredAt != null && registeredAt.toLocalDateTime().plusDays(1).isAfter(LocalDateTime.now());
    }

}
