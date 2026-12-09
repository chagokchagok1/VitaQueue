package com.example.orderservice.support;

import io.github.resilience4j.retry.annotation.Retry;
import io.github.resilience4j.springboot3.circuitbreaker.autoconfigure.CircuitBreakerAutoConfiguration;
import io.github.resilience4j.springboot3.retry.autoconfigure.RetryAutoConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.aop.AopAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 이번 수정의 원인을 재현하는 학습용 테스트.
 * 같은 @Retry라도 "같은 클래스 안에서 호출(self-invocation)"하면 프록시를 거치지 않아 적용되지 않는다.
 */
@SpringBootTest(classes = AopSelfInvocationTest.TestConfig.class,
        properties = {
                "resilience4j.retry.instances.demo.max-attempts=3",
                // application.yml의 default 설정(Feign 예외만 재시도)을 상속받으므로 데모용 예외를 재시도 대상으로 지정
                "resilience4j.retry.instances.demo.retry-exceptions=java.lang.IllegalStateException"
        })
class AopSelfInvocationTest {

    @ImportAutoConfiguration({AopAutoConfiguration.class,
            CircuitBreakerAutoConfiguration.class, RetryAutoConfiguration.class})
    @Import(FlakyService.class)
    static class TestConfig {
    }

    @Component
    static class FlakyService {
        private final AtomicInteger calls = new AtomicInteger();

        // 필드에 직접 접근하면 안 된다: 주입된 것은 CGLIB 프록시라 그 필드는 비어 있다(null). 메서드로 접근해야 원본에 위임된다.
        public int callCount() { return calls.get(); }
        public void reset() { calls.set(0); }

        @Retry(name = "demo")
        public void annotated() {
            calls.incrementAndGet();
            throw new IllegalStateException("fail");
        }

        // 예전 PaymentService.enterPayment → enterPaymentInit 와 같은 구조
        public void callsItself() {
            annotated();   // this.annotated() — 프록시가 아니라 원본 객체의 메서드를 직접 호출
        }
    }

    @Autowired
    FlakyService flakyService;   // 주입되는 것은 원본이 아니라 프록시

    @BeforeEach
    void setUp() {
        flakyService.reset();
    }

    @Test
    @DisplayName("다른 빈(여기서는 테스트)에서 프록시를 통해 호출하면 Retry가 적용된다")
    void viaProxy_retryApplied() {
        assertThatThrownBy(() -> flakyService.annotated()).isInstanceOf(IllegalStateException.class);
        assertThat(flakyService.callCount()).isEqualTo(3);
    }

    @Test
    @DisplayName("같은 클래스 안에서 호출하면 Retry가 적용되지 않는다 (self-invocation)")
    void selfInvocation_retryIgnored() {
        assertThatThrownBy(() -> flakyService.callsItself()).isInstanceOf(IllegalStateException.class);
        assertThat(flakyService.callCount()).isEqualTo(1);
    }
}
