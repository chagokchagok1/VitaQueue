package com.example.orderservice.errorful;

import feign.FeignException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 장애 연출 비교 실험용 엔드포인트 (서비스 B 역할).
 * product-service의 /errorful/case1~3을 Feign으로 호출하고, 결과·소요 시간·CB 상태를 돌려준다.
 *
 *   GET /errorful-test/case{1|2|3}?resilient=false  → Resilience4j 적용 전
 *   GET /errorful-test/case{1|2|3}?resilient=true   → 적용 후
 *
 * 실험용이라 기본은 꺼져 있고, 환경변수 ERRORFUL_ENABLED=true일 때만 등록된다.
 */
@RestController
@ConditionalOnProperty(name = "errorful.enabled", havingValue = "true")
public class ErrorfulTestController {

    private final ErrorfulCaller errorfulCaller;
    private final CircuitBreakerRegistry circuitBreakerRegistry;

    public ErrorfulTestController(ErrorfulCaller errorfulCaller, CircuitBreakerRegistry circuitBreakerRegistry) {
        this.errorfulCaller = errorfulCaller;
        this.circuitBreakerRegistry = circuitBreakerRegistry;
    }

    @GetMapping("/errorful-test/case{caseNo}")
    public ResponseEntity<ErrorfulTestResponse> call(@PathVariable("caseNo") int caseNo,
                                                     @RequestParam(defaultValue = "false") boolean resilient) {
        if (caseNo < 1 || caseNo > 3) {
            return ResponseEntity.badRequest().build();
        }
        long start = System.currentTimeMillis();
        HttpStatus status;
        String outcome;
        try {
            if (resilient) errorfulCaller.callResilient(caseNo);
            else errorfulCaller.callRaw(caseNo);
            status = HttpStatus.OK;
            outcome = "SUCCESS";
        } catch (CallNotPermittedException e) {
            status = HttpStatus.SERVICE_UNAVAILABLE;
            outcome = "CIRCUIT_OPEN";      // 상대를 호출하지 않고 즉시 실패
        } catch (FeignException e) {
            status = HttpStatus.BAD_GATEWAY;
            outcome = e.status() > 0 ? "UPSTREAM_" + e.status() : "UPSTREAM_TIMEOUT_OR_IO";
        }
        long elapsedMs = System.currentTimeMillis() - start;
        String circuitState = circuitBreakerRegistry.circuitBreaker(ErrorfulCaller.ERRORFUL).getState().name();
        return ResponseEntity.status(status)
                .body(new ErrorfulTestResponse(caseNo, resilient, outcome, elapsedMs, circuitState));
    }

    public record ErrorfulTestResponse(int caseNo, boolean resilient, String outcome,
                                       long elapsedMs, String circuitState) {
    }
}
