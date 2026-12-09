package com.example.orderservice.exception;

import com.example.orderservice.dto.response.ApiResponse;
import feign.FeignException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@Slf4j
@RestControllerAdvice
public class GlobalControllerAdvice {

    @ExceptionHandler(VitaQueueException.class)
    public ResponseEntity<?> applicationHandler(VitaQueueException e) {
      log.error("Error occurs {}", e.toString());
        return ResponseEntity.status(e.getErrorCode().getStatus())
                .body(ApiResponse.error(e.getErrorCode().name()));
    }

    // Circuit Breaker가 OPEN이라 호출 자체를 막은 경우: 기다리지 않고 바로 503
    @ExceptionHandler(CallNotPermittedException.class)
    public ResponseEntity<?> circuitOpenHandler(CallNotPermittedException e) {
        log.warn("Circuit Breaker OPEN: {}", e.getMessage());
        return serviceUnavailable();
    }

    // 연동 서비스 장애(5xx, 연결 실패, 타임아웃). 4xx는 FeignErrorDecoder가 VitaQueueException으로 바꾼다.
    @ExceptionHandler(FeignException.class)
    public ResponseEntity<?> feignHandler(FeignException e) {
        log.error("연동 서비스 호출 실패: status={}, message={}", e.status(), e.getMessage());
        return serviceUnavailable();
    }

    @ExceptionHandler(RuntimeException.class)
    public ResponseEntity<?> applicationHandler(RuntimeException e) {
      log.error("Error occurs {}", e.toString());
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiResponse.error(ErrorCode.INTERNAL_SERVER_ERROR.name()));
    }

    private ResponseEntity<?> serviceUnavailable() {
        return ResponseEntity.status(ErrorCode.EXTERNAL_SERVICE_UNAVAILABLE.getStatus())
                .body(ApiResponse.error(ErrorCode.EXTERNAL_SERVICE_UNAVAILABLE.name()));
    }
}
