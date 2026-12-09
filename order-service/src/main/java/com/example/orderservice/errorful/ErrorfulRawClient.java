package com.example.orderservice.errorful;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

/**
 * 장애 연출 API 호출용 Feign 클라이언트 (적용 전 비교군).
 * Resilience4j 없이 호출하며, 타임아웃도 Feign 기본값(60초)에 가깝게 둔다.
 * contextId로 다른 Feign 클라이언트와 설정(타임아웃)을 분리한다.
 */
@FeignClient(name = "product-service", contextId = "errorful-raw")
public interface ErrorfulRawClient {

    @GetMapping("/errorful/case{caseNo}")
    String call(@PathVariable("caseNo") int caseNo);
}
