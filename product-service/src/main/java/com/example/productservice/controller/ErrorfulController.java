package com.example.productservice.controller;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;
import java.time.LocalTime;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 장애 연출 API (서비스 A 역할).
 * order-service가 이 API를 Feign으로 호출하며 Circuit Breaker·Retry 적용 전후를 비교한다.
 *
 *   case1: 5% 확률로 500
 *   case2: 매분 0~10초 사이 요청은 10초 블로킹 후 503
 *   case3: 매분 0~10초 사이 요청은 500
 *
 * 실험용이라 기본은 꺼져 있고, 환경변수 ERRORFUL_ENABLED=true일 때만 등록된다.
 */
@RestController
@RequestMapping("/errorful")
@ConditionalOnProperty(name = "errorful.enabled", havingValue = "true")
public class ErrorfulController {

    private static final int CASE1_FAILURE_PERCENT = 5;
    private static final int FAILURE_WINDOW_SECONDS = 10;
    private static final long CASE2_BLOCKING_MILLIS = 10_000;

    private final Clock clock;

    public ErrorfulController() {
        this(Clock.systemDefaultZone());
    }

    ErrorfulController(Clock clock) {   // 테스트에서 시각을 고정하기 위한 생성자
        this.clock = clock;
    }

    @GetMapping("/case1")
    public ResponseEntity<String> case1() {
        if (ThreadLocalRandom.current().nextInt(100) < CASE1_FAILURE_PERCENT) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("case1 failure");
        }
        return ResponseEntity.ok("OK");
    }

    @GetMapping("/case2")
    public ResponseEntity<String> case2() throws InterruptedException {
        if (inFailureWindow()) {
            Thread.sleep(CASE2_BLOCKING_MILLIS);   // 요청 스레드를 10초 동안 붙잡는다(느린 장애)
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body("case2 failure");
        }
        return ResponseEntity.ok("OK");
    }

    @GetMapping("/case3")
    public ResponseEntity<String> case3() {
        if (inFailureWindow()) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("case3 failure");
        }
        return ResponseEntity.ok("OK");
    }

    private boolean inFailureWindow() {
        return LocalTime.now(clock).getSecond() < FAILURE_WINDOW_SECONDS;
    }
}
