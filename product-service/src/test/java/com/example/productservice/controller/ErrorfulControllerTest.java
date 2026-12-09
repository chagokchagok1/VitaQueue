package com.example.productservice.controller;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

class ErrorfulControllerTest {

    private static ErrorfulController at(String isoInstant) {
        return new ErrorfulController(Clock.fixed(Instant.parse(isoInstant), ZoneOffset.UTC));
    }

    @Test
    @DisplayName("case3: 매분 0~10초 사이에는 500, 그 외에는 200")
    void case3_failsOnlyInFirstTenSeconds() {
        assertThat(at("2026-12-08T10:00:05Z").case3().getStatusCode().value()).isEqualTo(500);
        assertThat(at("2026-12-08T10:00:30Z").case3().getStatusCode().value()).isEqualTo(200);
    }

    @Test
    @DisplayName("case2: 매분 10초 이후에는 바로 200 (0~10초 구간의 10초 블로킹은 실험에서 확인)")
    void case2_succeedsOutsideWindow() throws InterruptedException {
        assertThat(at("2026-12-08T10:00:30Z").case2().getStatusCode().value()).isEqualTo(200);
    }

    @Test
    @DisplayName("case1: 약 5% 확률로 500")
    void case1_failsAboutFivePercent() {
        ErrorfulController controller = new ErrorfulController();
        int failures = 0;
        for (int i = 0; i < 10_000; i++) {
            if (controller.case1().getStatusCode().value() == 500) failures++;
        }
        assertThat(failures).isBetween(350, 650);   // 5% ± 1.5%p
    }
}
