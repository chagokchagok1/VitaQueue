package com.example.orderservice.service;

import com.example.orderservice.client.ProductServiceAdapter;
import com.example.orderservice.exception.ErrorCode;
import com.example.orderservice.exception.VitaQueueException;
import com.example.orderservice.jpa.*;
import com.example.orderservice.scheduler.OrderStatusScheduler;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** 조건부 상태 변경은 DB의 행 잠금에 기대므로 실제 MySQL(Testcontainers)에서 검증한다. */
@Testcontainers
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ContextConfiguration(classes = OrderCancelConcurrencyTest.TestConfig.class)
@Transactional(propagation = Propagation.NOT_SUPPORTED)   // 서비스가 실제로 커밋·롤백하게 한다
class OrderCancelConcurrencyTest {

    @Container
    @SuppressWarnings("resource")
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:latest")
            // Testcontainers 기본 설정의 innodb_log_file_size는 최신 MySQL에서 없어져 서버가 시작되지 않는다
            .withConfigurationOverride("mysql-conf")
            .withStartupTimeoutSeconds(60)
            .withStartupAttempts(1);

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);
    }

    @Configuration
    @EntityScan(basePackageClasses = OrderEntity.class)
    @EnableJpaRepositories(basePackageClasses = OrderRepository.class)
    @Import(OrderCancelService.class)
    static class TestConfig {
    }

    private static final Long USER = 7L;

    @MockBean ProductServiceAdapter productServiceAdapter;
    @Autowired OrderRepository orderRepository;
    @Autowired OrderProductRepository orderProductRepository;
    @Autowired OrderCancelService orderCancelService;

    @Test
    @DisplayName("같은 주문을 동시에 10번 취소해도 한 번만 성공하고 재고 복구도 한 번만 요청한다")
    void concurrentCancel_onlyOneSucceeds() {
        Long orderId = paidOrder();
        // 첫 취소가 커밋하기 전에 나머지가 도착하도록 복구를 느리게 한다
        doAnswer(invocation -> { Thread.sleep(500); return null; }).when(productServiceAdapter).restoreStocks(any());

        AtomicInteger success = new AtomicInteger();
        AtomicInteger rejected = new AtomicInteger();
        CompletableFuture<?>[] futures = new CompletableFuture[10];
        for (int i = 0; i < futures.length; i++) {
            futures[i] = CompletableFuture.runAsync(() -> {
                try {
                    orderCancelService.cancelOrder(orderId, USER);
                    success.incrementAndGet();
                } catch (VitaQueueException e) {
                    if (e.getErrorCode() == ErrorCode.ORDER_CANCELLATION_NOT_ALLOWED) rejected.incrementAndGet();
                }
            }, command -> new Thread(command).start());
        }
        CompletableFuture.allOf(futures).join();

        assertThat(success.get()).isEqualTo(1);
        assertThat(rejected.get()).isEqualTo(9);
        verify(productServiceAdapter, times(1)).restoreStocks(any());
        assertThat(statusOf(orderId)).isEqualTo(OrderStatus.CANCELLED);
        assertThat(orderProductRepository.findByOrderId(orderId)).extracting(OrderProductEntity::getStatus)
                .containsOnly(OrderStatus.CANCELLED);
    }

    @Test
    @DisplayName("재고 복구가 실패하면 주문은 결제 완료로 남고, 다시 취소할 수 있다")
    void failedRestore_canBeCancelledAgain() {
        Long orderId = paidOrder();
        doThrow(new VitaQueueException(ErrorCode.PRODUCT_STOCK_NOT_FOUND)).doNothing()
                .when(productServiceAdapter).restoreStocks(any());

        assertThatThrownBy(() -> orderCancelService.cancelOrder(orderId, USER)).isInstanceOf(VitaQueueException.class);
        assertThat(statusOf(orderId)).isEqualTo(OrderStatus.PAYMENT_SUCCESS);

        orderCancelService.cancelOrder(orderId, USER);
        assertThat(statusOf(orderId)).isEqualTo(OrderStatus.CANCELLED);
    }

    @Test
    @DisplayName("배송 스케줄러가 주문을 읽은 직후 취소되면, 취소를 배송 중으로 덮어쓰지 않는다")
    void scheduler_doesNotOverwriteCancel() {
        Long orderId = paidOrder();
        OrderRepository cancelledAfterRead = mock(OrderRepository.class, delegatesTo(orderRepository));
        doAnswer(invocation -> {
            List<OrderEntity> orders = orderRepository.findAllByStatusAndRegisteredAtBefore(
                    invocation.getArgument(0), invocation.getArgument(1));
            assertThat(orders).extracting(OrderEntity::getId).contains(orderId);
            orderCancelService.cancelOrder(orderId, USER);
            return orders;
        }).when(cancelledAfterRead).findAllByStatusAndRegisteredAtBefore(eq(OrderStatus.PAYMENT_SUCCESS), any());

        new OrderStatusScheduler(cancelledAfterRead, orderProductRepository).updateOrderStatuses();

        assertThat(statusOf(orderId)).isEqualTo(OrderStatus.CANCELLED);
    }

    private Long paidOrder() {
        OrderEntity order = orderRepository.save(OrderEntity.builder().userId(USER).totalPrice(BigDecimal.TEN)
                .status(OrderStatus.PAYMENT_SUCCESS).build());
        orderProductRepository.saveAll(List.of(orderProduct(order, 1L), orderProduct(order, 2L)));
        return order.getId();
    }

    private static OrderProductEntity orderProduct(OrderEntity order, Long productId) {
        return OrderProductEntity.builder().order(order).userId(USER).productId(productId).quantity(1)
                .price(BigDecimal.ONE).status(OrderStatus.CREATED).build();
    }

    private OrderStatus statusOf(Long orderId) {
        return orderRepository.findById(orderId).orElseThrow().getStatus();
    }
}
