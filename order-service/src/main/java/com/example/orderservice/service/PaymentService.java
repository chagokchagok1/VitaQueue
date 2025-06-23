package com.example.orderservice.service;

import com.example.orderservice.client.ProductServiceClient;
import com.example.orderservice.exception.ErrorCode;
import com.example.orderservice.exception.VitaQueueException;
import com.example.orderservice.jpa.*;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.concurrent.TimeUnit;

@Service
@Slf4j
public class PaymentService {

    private final OrderRepository orderRepository;
    private final OrderProductRepository orderProductRepository;
    private final ProductServiceClient productService;
    private final RedissonClient redissonClient;

    public PaymentService(OrderRepository orderRepository,
                          OrderProductRepository orderProductRepository,
                          ProductServiceClient productService,
                          RedissonClient redissonClient) {
        this.orderRepository = orderRepository;
        this.orderProductRepository = orderProductRepository;
        this.productService = productService;
        this.redissonClient = redissonClient;
    }

    // 1) 결제 진입
    @Retry(name = "paymentInit", fallbackMethod = "enterFallback")
    @CircuitBreaker(name = "paymentInit", fallbackMethod = "enterFallback")
    public String enterPaymentInit(Long orderId) {
        OrderEntity order = getOrder(orderId);
        if (order.getStatus() != OrderStatus.CREATED) {
            throw new VitaQueueException(ErrorCode.INVALID_ORDER_FOR_PAYMENT, "결제를 위한 주문 상태가 아닙니다.");
        }
        // 외부 API 호출 시뮬레이션
        if (Math.random() < 0.2) {
            throw new VitaQueueException(ErrorCode.PAYMENT_FAILED, "결제 진입 시뮬레이션 실패");
        }
        return "checkoutUrl-for-" + orderId;
    }

    @Transactional
    public String markPaymentEntered(Long orderId, String checkoutUrl) {
        OrderEntity order = getOrder(orderId);
        order.updateStatus(OrderStatus.PAYMENT_ENTERED);
        orderRepository.save(order);
        return checkoutUrl;
    }

    public String enterPayment(Long orderId) {
        String url = enterPaymentInit(orderId);
        return markPaymentEntered(orderId, url);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public String enterFallback(Long orderId, Throwable ex) {
        log.error("enterPayment fallback, orderId={}, error={}", orderId, ex.toString());
        OrderEntity order = getOrder(orderId);
        order.updateStatus(OrderStatus.PAYMENT_FAILED);
        restoreStockWithLock(order);
        orderRepository.save(order);
        return "결제 진입에 일시 장애가 발생했습니다. 잠시 후 다시 시도해주세요.";
    }

// 2) 결제 시도
@Retry(name = "payment", fallbackMethod = "paymentFallback")
@CircuitBreaker(name = "payment", fallbackMethod = "paymentFallback")
public void processPaymentRequest(Long orderId) {
    OrderEntity order = getOrder(orderId);
    if (order.getStatus() != OrderStatus.PAYMENT_ENTERED) {
        throw new VitaQueueException(ErrorCode.INVALID_ORDER_FOR_PAYMENT, "결제를 위한 주문 상태가 아닙니다.");
    }
    if (Math.random() < 0.2) {
        throw new VitaQueueException(ErrorCode.PAYMENT_FAILED, "결제 시도 시뮬레이션 실패");
    }
    // 실제 PG 승인 로직 추가 위치
}

    @Transactional
    public String finalizePayment(Long orderId) {
        OrderEntity order = getOrder(orderId);
        order.updateStatus(OrderStatus.PAYMENT_SUCCESS);
        orderRepository.save(order);
        // 추가 Outbox 이벤트 저장

//        List<OrderProductEntity> products = orderProductRepository.findByOrder(order);
//        for (OrderProductEntity op : products) {
//            String lockKey = "product-Stock:" + op.getProductId();
//            RLock lock = redissonClient.getLock(lockKey);
//            try {
//                if (lock.tryLock(10, 5, TimeUnit.SECONDS)) {
//                    productService.decreaseStock(op.getProductId(), op.getQuantity());
//                    op.updateStatus(OrderStatus.PAYMENT_SUCCESS);
//                } else {
//                    throw new VitaQueueException(ErrorCode.LOCK_ACQUISITION_FAILED,
//                            "재고 감소 중 락 획득 실패");
//                }
//            } catch (InterruptedException e) {
//                throw new VitaQueueException(ErrorCode.LOCK_ERROR, "락 대기 중 인터럽트 발생");
//            } finally {
//                if (lock.isHeldByCurrentThread()) {
//                    lock.unlock();
//                }
//            }
//        }
        return "결제가 완료되었습니다.";
    }

    public String processPayment(Long orderId) {
        processPaymentRequest(orderId);
        return finalizePayment(orderId);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public String paymentFallback(Long orderId, Throwable ex) {
        log.error("processPayment fallback, orderId={}, error={}", orderId, ex.toString());
        OrderEntity order = getOrder(orderId);
        order.updateStatus(OrderStatus.PAYMENT_FAILED);

        List<OrderProductEntity> products = orderProductRepository.findByOrder(order);
        boolean deducted = products.stream()
                .anyMatch(op -> op.getStatus() == OrderStatus.PAYMENT_SUCCESS);
        if (deducted) {
            restoreStockWithLock(order);
        }
        orderRepository.save(order);
        return "결제 서비스에 일시 장애가 발생했습니다. 잠시 후 다시 시도해주세요.";
    }

    private void restoreStockWithLock(OrderEntity order) {
        List<OrderProductEntity> products = orderProductRepository.findByOrder(order);
        for (OrderProductEntity op : products) {
            String lockKey = "product-Stock:" + op.getProductId();
            RLock lock = redissonClient.getLock(lockKey);
            try {
                if (lock.tryLock(10, 5, TimeUnit.SECONDS)) {
                    productService.increaseStock(op.getProductId(), op.getQuantity());
                    op.updateStatus(OrderStatus.PAYMENT_FAILED);
                } else {
                    log.warn("재고 복구 중 락 획득 실패: 상품 ID {}", op.getProductId());
                }
            } catch (InterruptedException e) {
                throw new VitaQueueException(ErrorCode.LOCK_ERROR, "재고 복구 중 인터럽트 발생");
            } finally {
                if (lock.isHeldByCurrentThread()) {
                    lock.unlock();
                }
            }
        }
        orderProductRepository.saveAll(products);
    }

    private OrderEntity getOrder(Long orderId) {
        return orderRepository.findById(orderId)
                .orElseThrow(() -> new VitaQueueException(ErrorCode.ORDER_NOT_FOUND,
                        "해당 주문이 존재하지 않습니다."));
    }

}
