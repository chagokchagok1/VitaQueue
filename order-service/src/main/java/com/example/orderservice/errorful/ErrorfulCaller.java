package com.example.orderservice.errorful;

import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 같은 장애 연출 API를 Resilience4j 적용 전/후 두 방식으로 호출한다.
 * 애노테이션이 프록시로 동작하도록 컨트롤러와 다른 빈으로 분리했다.
 */
@Component
@ConditionalOnProperty(name = "errorful.enabled", havingValue = "true")
public class ErrorfulCaller {

    public static final String ERRORFUL = "errorful";

    private final ErrorfulRawClient rawClient;
    private final ErrorfulResilientClient resilientClient;

    public ErrorfulCaller(ErrorfulRawClient rawClient, ErrorfulResilientClient resilientClient) {
        this.rawClient = rawClient;
        this.resilientClient = resilientClient;
    }

    /** 적용 전: 실패·지연이 그대로 호출자에게 전달된다. */
    public String callRaw(int caseNo) {
        return rawClient.call(caseNo);
    }

    /** 적용 후: 실패는 재시도하고, 실패가 쌓이면 Circuit Breaker가 열려 즉시 실패(fail fast)한다. */
    @Retry(name = ERRORFUL)
    @CircuitBreaker(name = ERRORFUL)
    public String callResilient(int caseNo) {
        return resilientClient.call(caseNo);
    }
}
