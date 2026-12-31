package com.example.productservice.exception;

import com.example.productservice.dto.response.ApiResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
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

    // 읽을 수 없는 본문(시간대가 없는 오픈 시각 등)은 서버 오류가 아니라 잘못된 요청이다
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<?> unreadableBodyHandler(HttpMessageNotReadableException e) {
        log.warn("요청 본문을 읽지 못함: {}", e.getMessage());
        return ResponseEntity.status(ErrorCode.INVALID_REQUEST_BODY.getStatus())
                .body(ApiResponse.error(ErrorCode.INVALID_REQUEST_BODY.name()));
    }

    @ExceptionHandler(RuntimeException.class)
    public ResponseEntity<?> applicationHandler(RuntimeException e) {
      log.error("Error occurs {}", e.toString());
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiResponse.error(ErrorCode.INTERNAL_SERVER_ERROR.name()));
    }
}
