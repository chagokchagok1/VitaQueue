package com.example.orderservice.service;

import com.example.orderservice.client.ProductServiceAdapter;
import com.example.orderservice.dto.request.OrderRequest;
import com.example.orderservice.dto.request.StockDecreaseRequest;
import com.example.orderservice.dto.response.ProductResponse;
import com.example.orderservice.exception.ErrorCode;
import com.example.orderservice.exception.VitaQueueException;
import com.example.orderservice.jpa.OrderEntity;
import com.example.orderservice.jpa.OrderProductRepository;
import com.example.orderservice.jpa.OrderRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class OrderCreateServiceTest {

    private static final Instant ORDERED_AT = Instant.parse("2027-01-01T10:00:00Z");

    OrderRepository orderRepository = mock(OrderRepository.class);
    OrderProductRepository orderProductRepository = mock(OrderProductRepository.class);
    ProductServiceAdapter productServiceAdapter = mock(ProductServiceAdapter.class);
    OrderCreateService orderCreateService =
            new OrderCreateService(orderRepository, orderProductRepository, productServiceAdapter, Duration.ofMinutes(5));

    @BeforeEach
    void setUp() {
        when(orderRepository.save(any())).thenAnswer(invocation -> {
            OrderEntity order = invocation.getArgument(0);
            ReflectionTestUtils.setField(order, "registeredAt", Timestamp.from(ORDERED_AT));   // @PrePersist 대신
            return order;
        });
    }

    @Test
    @DisplayName("재고 차감은 DB 작업을 모두 실행한 뒤 마지막에, 상품 전체를 한 번에 요청한다")
    void decreasesAllStocksOnceAtTheEnd() {
        givenStock(1L, 10);
        givenStock(2L, 10);

        orderCreateService.saveOrder(List.of(item(1L, 1), item(2L, 3)), 7L);

        InOrder inOrder = inOrder(orderProductRepository, orderRepository, productServiceAdapter);
        inOrder.verify(orderProductRepository).saveAll(any());
        inOrder.verify(orderRepository).flush();
        inOrder.verify(productServiceAdapter).decreaseStocks(
                new StockDecreaseRequest(7L, List.of(new StockDecreaseRequest.Item(1L, 1), new StockDecreaseRequest.Item(2L, 3))));
        inOrder.verifyNoMoreInteractions();
    }

    @Test
    @DisplayName("주문 응답으로 결제 기한을 알려 준다")
    void returnsPaymentDeadline() {
        givenStock(1L, 10);

        assertThat(orderCreateService.saveOrder(List.of(item(1L, 1)), 7L).paymentDeadline())
                .isEqualTo(ORDERED_AT.plus(Duration.ofMinutes(5)));
    }

    @Test
    @DisplayName("뒤 상품이 이미 품절이면 재고 차감을 요청하지 않는다")
    void soldOutProduct_neverRequestsDecrease() {
        givenStock(1L, 10);
        givenStock(2L, 0);

        assertThatThrownBy(() -> orderCreateService.saveOrder(List.of(item(1L, 1), item(2L, 1)), 7L))
                .isInstanceOf(VitaQueueException.class);

        verify(productServiceAdapter, never()).decreaseStocks(any());
    }

    @Test
    @DisplayName("오픈 전 상품이 있으면 주문을 저장하지 않고 거절한다")
    void beforeOpen_isRejectedWithoutWriting() {
        givenProduct(1L, 10, true);
        givenProduct(2L, 10, false);

        assertThatThrownBy(() -> orderCreateService.saveOrder(List.of(item(1L, 1), item(2L, 1)), 7L))
                .isInstanceOfSatisfying(VitaQueueException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.SALE_NOT_OPEN));

        verifyNoInteractions(orderRepository, orderProductRepository);
        verify(productServiceAdapter, never()).decreaseStocks(any());
    }

    private void givenStock(Long productId, int stock) {
        givenProduct(productId, stock, true);
    }

    private void givenProduct(Long productId, int stock, boolean saleOpen) {
        when(productServiceAdapter.getProduct(productId))
                .thenReturn(new ProductResponse(productId, "상품", 1L, BigDecimal.valueOf(1000), "설명", stock, saleOpen));
    }

    private static OrderRequest item(Long productId, Integer quantity) {
        return new OrderRequest(productId, quantity, "서울시 테스트구 테스트로 1길 1", "010-1234-5678");
    }
}
