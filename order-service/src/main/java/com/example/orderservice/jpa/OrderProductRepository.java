package com.example.orderservice.jpa;


import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.util.List;

public interface OrderProductRepository extends JpaRepository<OrderProductEntity, Long> {
    List<OrderProductEntity> findByOrder(OrderEntity order);

    List<OrderProductEntity> findByOrderId(Long orderId);

    List<OrderProductEntity> findAllByStatusAndRegisteredAtBefore(OrderStatus orderStatus, Timestamp timestamp);

    /**
     * 지금 상태가 from일 때만 to로 바꾸고, 바뀐 행의 수(0 또는 1)를 돌려준다.
     * 확인과 변경이 SQL 하나라 동시에 요청해도 한 건만 성공한다. 늦은 요청은 앞 트랜잭션이 끝날 때까지 기다렸다가 최신 상태로 판정된다.
     */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE OrderProductEntity p SET p.status = :to, p.updatedAt = :now WHERE p.id = :id AND p.status = :from")
    int changeStatus(@Param("id") Long id, @Param("from") OrderStatus from, @Param("to") OrderStatus to, @Param("now") Timestamp now);
}
