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
import java.util.List;

@Service
@Slf4j
public class OrderCancelService {

    private static final List<OrderStatus> CANCELLABLE =
            List.of(OrderStatus.CREATED, OrderStatus.PAYMENT_ENTERED, OrderStatus.PAYMENT_SUCCESS);

    private final OrderRepository orderRepository;
    private final OrderProductRepository orderProductRepository;
    private final ProductServiceAdapter productServiceAdapter;

    public OrderCancelService(OrderRepository orderRepository,
                              OrderProductRepository orderProductRepository,
                              ProductServiceAdapter productServiceAdapter) {
        this.orderRepository = orderRepository;
        this.orderProductRepository = orderProductRepository;
        this.productServiceAdapter = productServiceAdapter;
    }

    @Transactional
    public void cancelOrder(Long orderId, Long userId) {
        // 주문 ID로 주문 정보를 조회
        OrderEntity order = getOrderInfo(orderId);

        // 주문에 대한 권한을 확인
        if (!checkUserId(userId, order)) {
            throw new VitaQueueException(ErrorCode.INVALID_PERMISSION, "해당 주문에 대한 권한이 없습니다.");
        }

        if (!cancelAndRestore(orderId, CANCELLABLE)) {
            throw new VitaQueueException(ErrorCode.ORDER_CANCELLATION_NOT_ALLOWED, "배송 중 이전에만 주문을 취소할 수 있습니다.");
        }
    }

    /**
     * 결제하지 않은 주문을 취소하고 재고를 돌려놓는다. 그사이 결제되었거나 이미 취소된 주문이면 아무것도 하지 않고 false를 돌려준다.
     */
    @Transactional
    public boolean expireOrder(Long orderId) {
        return cancelAndRestore(orderId, OrderStatus.UNPAID);
    }

    private boolean cancelAndRestore(Long orderId, List<OrderStatus> from) {
        // from일 때만 취소로 바꾼다. 먼저 읽은 상태로 판단하면 동시에 온 취소나 결제가 함께 통과한다
        if (orderRepository.changeStatus(orderId, from, OrderStatus.CANCELLED, Timestamp.from(Instant.now())) == 0) {
            return false;
        }

        // 상품 상태 변경까지 DB에 먼저 반영하고, 되돌릴 수 없는 재고 복구는 마지막에 한 번만 요청한다
        List<OrderProductEntity> orderProducts = orderProductRepository.findByOrderId(orderId);
        orderProducts.forEach(orderProduct -> orderProduct.updateStatus(OrderStatus.CANCELLED));
        orderProductRepository.flush();
        productServiceAdapter.restoreStocks(new StockRestoreRequest(orderId, orderProducts.stream()
                .map(orderProduct -> new StockRestoreRequest.Item(orderProduct.getProductId(), orderProduct.getQuantity()))
                .toList()));
        return true;
    }

    // 주문 조회
    private OrderEntity getOrderInfo(Long orderId) {
        OrderEntity order = orderRepository.findById(orderId).orElse(null);
        if (order == null) throw new VitaQueueException(ErrorCode.ORDER_NOT_FOUND, "해당 주문이 존재하지 않습니다.");
        return order;
    }

    private static boolean checkUserId(Long userId, OrderEntity order) {
        return order.getUserId().equals(userId);
    }

}
