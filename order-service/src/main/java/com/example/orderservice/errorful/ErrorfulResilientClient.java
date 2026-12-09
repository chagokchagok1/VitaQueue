package com.example.orderservice.errorful;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

/**
 * 장애 연출 API 호출용 Feign 클라이언트 (적용 후 비교군).
 * 짧은 타임아웃을 쓰고, {@link ErrorfulCaller#callResilient}에서 Circuit Breaker·Retry로 감싼다.
 */
@FeignClient(name = "product-service", contextId = "errorful-resilient")
public interface ErrorfulResilientClient {

    @GetMapping("/errorful/case{caseNo}")
    String call(@PathVariable("caseNo") int caseNo);
}
