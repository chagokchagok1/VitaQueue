package com.example.orderservice.client;

import com.example.orderservice.exception.ErrorCode;
import com.example.orderservice.exception.VitaQueueException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import feign.Response;
import feign.codec.ErrorDecoder;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;

/**
 * Feign 오류 응답을 예외로 바꾸는 규칙.
 *
 * - 4xx: 상대 서비스가 "요청이 잘못됐다"고 답한 것(재고 부족, 상품 없음 등). 장애가 아니라 비즈니스 결과이므로
 *        VitaQueueException으로 바꾼다. → Circuit Breaker 실패율·Retry 대상에서 제외(application.yml의 ignore-exceptions).
 * - 5xx: 상대 서비스 장애. 기본 디코더로 FeignException을 만든다. → CB 실패로 집계되고 조회는 재시도된다.
 *
 * 이 빈은 모든 @FeignClient에 공통으로 적용된다.
 */
@Slf4j
@Component
public class FeignErrorDecoder implements ErrorDecoder {

    private final ErrorDecoder defaultDecoder = new ErrorDecoder.Default();
    private final ObjectMapper objectMapper;

    public FeignErrorDecoder(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public Exception decode(String methodKey, Response response) {
        int status = response.status();
        if (status >= 400 && status < 500) {
            ErrorCode errorCode = readErrorCode(response);
            log.info("연동 서비스 4xx 응답: method={}, status={}, errorCode={}", methodKey, status, errorCode);
            return new VitaQueueException(errorCode);
        }
        return defaultDecoder.decode(methodKey, response);
    }

    /** 상대 서비스의 응답 본문 {"resultCode":"STOCK_NOT_ENOUGH", ...}에서 같은 이름의 ErrorCode를 찾는다. */
    private ErrorCode readErrorCode(Response response) {
        if (response.body() == null) return ErrorCode.UPSTREAM_BAD_REQUEST;
        try (InputStream body = response.body().asInputStream()) {
            JsonNode resultCode = objectMapper.readTree(body).path("resultCode");
            return Arrays.stream(ErrorCode.values())
                    .filter(code -> code.name().equals(resultCode.asText()))
                    .findFirst()
                    .orElse(ErrorCode.UPSTREAM_BAD_REQUEST);
        } catch (IOException e) {
            return ErrorCode.UPSTREAM_BAD_REQUEST;
        }
    }
}
