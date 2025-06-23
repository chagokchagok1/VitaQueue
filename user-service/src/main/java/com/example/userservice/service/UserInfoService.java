package com.example.userservice.service;

import com.example.userservice.client.OrderServiceClient;
import com.example.userservice.dto.request.UserUpdateRequest;
import com.example.userservice.dto.response.OrderProductResponse;
import com.example.userservice.dto.response.UserInfoResponse;
import com.example.userservice.exception.ErrorCode;
import com.example.userservice.exception.VitaQueueException;
import com.example.userservice.jpa.UserEntity;
import com.example.userservice.jpa.UserRepository;
import com.example.userservice.util.EncryptionUtil;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collections;
import java.util.List;

@Service
@Slf4j
public class UserInfoService {

    UserRepository userRepository;
    OrderServiceClient orderServiceClient;

    @Autowired
    public UserInfoService(UserRepository userRepository,
                           OrderServiceClient orderServiceClient) {
        this.userRepository = userRepository;
        this.orderServiceClient = orderServiceClient;
    }

    public UserInfoResponse getUserInfo(Long userId) throws Exception {
        // 회원 정보와 주문 목록 반환
        UserEntity userEntity = getUserEntity(userId);
        List<OrderProductResponse> orders = getOrderByUserid(userId);
        return UserInfoResponse.fromEntity(UserEntity.decryptSensitiveData(userEntity), orders);
    }

    @Retry(name = "getOrderProduct", fallbackMethod = "fallbackGetOrderByUserId")
    @CircuitBreaker(name = "getOrderProduct", fallbackMethod = "fallbackGetOrderByUserId")
    public List<OrderProductResponse> getOrderByUserid(Long userId) {
        return orderServiceClient.getOrderByUser(userId).getResult();
    }

    public List<OrderProductResponse> fallbackGetOrderByUserId(Long productId, Throwable ex) {
        log.error("OrderService 장애로 주문 조회 실패: productId={}, 이유={}", productId, ex.toString());
        return Collections.emptyList();
    }

    @Transactional
    public void updateUserInfo(UserUpdateRequest request, Long userId) throws Exception {
        UserEntity userEntity = getUserEntity(userId);

        if (request.getAddress() != null) userEntity.setAddress(EncryptionUtil.encrypt(request.getAddress()));
        if (request.getPhone() != null) userEntity.setPhone(EncryptionUtil.encrypt(request.getPhone()));
    }

    //유저Id로 유저 확인
    public UserEntity getUserEntity(Long userId) {
        UserEntity userEntity = userRepository.findById(userId).orElse(null);
        if (userEntity == null) throw new VitaQueueException(ErrorCode.USER_NOT_FOUND);
        return userEntity;
    }
}
