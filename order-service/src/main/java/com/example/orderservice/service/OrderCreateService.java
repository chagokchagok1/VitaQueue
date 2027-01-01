package com.example.orderservice.service;

import com.example.orderservice.client.ProductServiceAdapter;
import com.example.orderservice.dto.request.OrderRequest;
import com.example.orderservice.dto.request.StockDecreaseRequest;
import com.example.orderservice.dto.response.OrderCreateResponse;
import com.example.orderservice.dto.response.ProductResponse;
import com.example.orderservice.exception.ErrorCode;
import com.example.orderservice.exception.VitaQueueException;
import com.example.orderservice.jpa.*;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.stream.IntStream;

@Service
@Slf4j
public class OrderCreateService {

    private final OrderRepository orderRepository;
    private final OrderProductRepository orderProductRepository;
    private final ProductServiceAdapter productServiceAdapter;
    private final Duration paymentTimeout;

    public OrderCreateService(OrderRepository orderRepository,
                              OrderProductRepository orderProductRepository,
                              ProductServiceAdapter productServiceAdapter,
                               @Value("${order.payment-timeout}") Duration paymentTimeout) {
        this.orderRepository = orderRepository;
        this.orderProductRepository = orderProductRepository;
        this.productServiceAdapter = productServiceAdapter;
        this.paymentTimeout = paymentTimeout;
    }

    // 주문 생성
    @Transactional
    public OrderCreateResponse saveOrder(List<OrderRequest> orderSaveRequestList, Long userId) {

        validateOrderRequest(orderSaveRequestList);

        String address = extractAddress(orderSaveRequestList);
        String phone = extractPhone(orderSaveRequestList);

        // 살 수 없는 주문은 DB에 쓰기 전에 거절한다
        List<ProductResponse> products = orderSaveRequestList.stream().map(this::getOrderableProduct).toList();

        OrderEntity savedOrder = createOrder(userId, address, phone);
        List<OrderProductEntity> orderProductList = createOrderProducts(userId, orderSaveRequestList, products, savedOrder);
        orderProductRepository.saveAll(orderProductList);
        updateTotalPrice(savedOrder, orderProductList);

        // 재고 차감은 이 트랜잭션이 롤백돼도 되돌아가지 않는다. 차감 뒤에 실패할 작업이 남지 않도록
        // 밀려 있는 SQL(총액 UPDATE)을 먼저 실행하고, 차감은 마지막에 한 번만 호출한다
        orderRepository.flush();
        productServiceAdapter.decreaseStocks(toStockRequest(userId, orderSaveRequestList));
        return new OrderCreateResponse(savedOrder.getId(), savedOrder.paymentDeadline(paymentTimeout));
    }

    private void validateOrderRequest(List<OrderRequest> orderRequests) {
        if (orderRequests == null || orderRequests.isEmpty()) {
            throw new IllegalArgumentException("주문 요청이 비어 있습니다.");
        }
    }

    private String extractAddress(List<OrderRequest> orderRequests) {
        return orderRequests.get(0).getAddress();
    }

    private String extractPhone(List<OrderRequest> orderRequests) {
        return orderRequests.get(0).getPhone();
    }

    private OrderEntity createOrder(Long userId, String address, String phone) {
        return orderRepository.save(OrderEntity.builder()
                .userId(userId)
                .deliveryAddress(address)
                .receiverPhone(phone)
                .build());
    }

    /**
     * 오픈 전이거나 이미 품절인 주문을 빨리 거절하기 위한 확인이다. 이 뒤에 재고가 바뀔 수 있으므로
     * 실제 판정은 product-service가 차감할 때 다시 한다.
     */
    private ProductResponse getOrderableProduct(OrderRequest orderRequest) {
        ProductResponse product = productServiceAdapter.getProduct(orderRequest.getProductId());
        if (Boolean.FALSE.equals(product.getSaleOpen())) {
            throw new VitaQueueException(ErrorCode.SALE_NOT_OPEN);
        }
        if (orderRequest.getQuantity() > product.getStock()) {
            throw new VitaQueueException(ErrorCode.STOCK_NOT_ENOUGH, "재고가 부족합니다.");
        }
        return product;
    }

    // products는 orderRequests와 같은 순서다
    private List<OrderProductEntity> createOrderProducts(Long userId, List<OrderRequest> orderRequests,
                                                         List<ProductResponse> products, OrderEntity savedOrder) {
        return IntStream.range(0, orderRequests.size())
                .mapToObj(i -> createOrderProduct(userId, savedOrder, orderRequests.get(i), products.get(i).getPrice()))
                .toList();
    }

    private OrderProductEntity createOrderProduct(Long userId, OrderEntity savedOrder, OrderRequest orderRequest, BigDecimal price) {
        return OrderProductEntity.builder()
                .order(savedOrder)
                .userId(userId)
                .productId(orderRequest.getProductId())
                .quantity(orderRequest.getQuantity())
                .price(price.multiply(BigDecimal.valueOf(orderRequest.getQuantity())))
                .status(OrderStatus.CREATED)
                .build();
    }

    private StockDecreaseRequest toStockRequest(Long userId, List<OrderRequest> orderRequests) {
        return new StockDecreaseRequest(userId, orderRequests.stream()
                .map(request -> new StockDecreaseRequest.Item(request.getProductId(), request.getQuantity()))
                .toList());
    }

    private void updateTotalPrice(OrderEntity order, List<OrderProductEntity> orderProducts) {
        BigDecimal totalPrice = orderProducts.stream()
                .map(OrderProductEntity::getPrice)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        order.updateTotalPrice(totalPrice);
    }

}
