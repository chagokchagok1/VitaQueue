package com.example.orderservice.service;

import com.example.orderservice.client.ProductServiceAdapter;
import com.example.orderservice.dto.response.OrderProductResponse;
import com.example.orderservice.dto.response.ProductResponse;
import com.example.orderservice.exception.ErrorCode;
import com.example.orderservice.exception.VitaQueueException;
import com.example.orderservice.jpa.OrderEntity;
import com.example.orderservice.jpa.OrderProductEntity;
import com.example.orderservice.jpa.OrderProductRepository;
import com.example.orderservice.jpa.OrderRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

@Service
@Slf4j
public class OrderReadService {

    private final OrderRepository orderRepository;
    private final OrderProductRepository orderProductRepository;
    private final ProductServiceAdapter productServiceAdapter;
    private final Duration paymentTimeout;

    public OrderReadService(OrderRepository orderRepository,
                            OrderProductRepository orderProductRepository,
                            ProductServiceAdapter productServiceAdapter,
                            @Value("${order.payment-timeout}") Duration paymentTimeout) {
        this.orderRepository = orderRepository;
        this.orderProductRepository = orderProductRepository;
        this.productServiceAdapter = productServiceAdapter;
        this.paymentTimeout = paymentTimeout;
    }

    // 특정 주문 상세 조회
    public List<OrderProductResponse> getOrder(Long orderId, Long userId) {
        // 주문 ID로 주문 정보 조회
        OrderEntity order = orderRepository.findById(orderId).orElseThrow(null);
        if (order == null) throw new VitaQueueException(ErrorCode.ORDER_NOT_FOUND, "해당 주문이 존재하지 않습니다.");

        // 주문에 대한 권한 확인
        if (!order.getUserId().equals(userId)) throw new VitaQueueException(ErrorCode.INVALID_PERMISSION, "해당 주문에 대한 권한이 없습니다.");

        // 주문 상품 엔티티 목록 조회
        List<OrderProductEntity> orderProductEntities = orderProductRepository.findByOrderId(orderId);

        // 주문 상품 목록을 Response값으로 변환
        List<OrderProductResponse> orderProductResponseList = new ArrayList<>();
        for (OrderProductEntity orderProductEntity : orderProductEntities) {
            ProductResponse productResponse = getProductResponse(orderProductEntity);
            String safeName = (productResponse.getName() != null ? productResponse.getName() : "알 수 없는 상품");
            orderProductResponseList.add(OrderProductResponse.of(order, orderProductEntity, safeName, paymentTimeout));
        }
        return orderProductResponseList;
    }


    // 특정 사용자의 모든 주문 목록 조회
    public List<OrderProductResponse> getOrdersByUserId(Long userId) {
        // 주문 정보 조회
        List<OrderEntity> orders = orderRepository.findByUserId(userId);
        if (orders == null) return null;

        // 상세 주문 정보 리스트 초기화
        List<OrderProductResponse> orderProductResponseList = new ArrayList<>();

        // 각 주문에 대한 상세 주문 조회 및 추가
        for (OrderEntity orderEntity : orders) {
            List<OrderProductEntity> products = orderProductRepository.findByOrderId(orderEntity.getId());

            for (OrderProductEntity product : products) {
                ProductResponse productResponse = getProductResponse(product);
                String safeName = (productResponse.getName() != null ? productResponse.getName() : "알 수 없는 상품");
                OrderProductResponse response = OrderProductResponse.of(orderEntity, product, safeName, paymentTimeout);
                orderProductResponseList.add(response); // 변환된 객체를 리스트에 추가
            }
        }
        return orderProductResponseList;
    }

    // 상품 서비스 장애 시에도 주문 내역은 보여주도록, 실패하면 빈 상품(이름 "알 수 없는 상품")으로 대체된다
    private ProductResponse getProductResponse(OrderProductEntity orderProductEntity) {
        return productServiceAdapter.getProductOrUnknown(orderProductEntity.getProductId());
    }
}
