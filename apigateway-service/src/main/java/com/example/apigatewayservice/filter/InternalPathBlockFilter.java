package com.example.apigatewayservice.filter;

import lombok.extern.slf4j.Slf4j;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.util.UriUtils;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;
import java.util.Set;

/**
 * 서비스 간 내부 API(/internal)와 각 서비스의 actuator로 가는 요청을 게이트웨이에서 차단한다.
 *
 * 라우트의 Path 패턴(/*&#47;internal/**)만으로는 막을 수 없었다.
 * /product-service//internal/... 처럼 빈 세그먼트를 넣으면 패턴에는 안 걸리지만,
 * 백엔드(Spring MVC)는 경로를 정규화해 /internal/... 로 처리해 버린다.
 * 그래서 백엔드와 같은 방식으로 경로를 정규화(디코딩, 빈 세그먼트·./.. 처리, ;파라미터 제거)한 뒤 세그먼트 단위로 검사한다.
 *
 * GlobalFilter는 라우팅되는 요청에만 적용되므로 게이트웨이 자신의 /actuator/health 등에는 영향이 없다.
 */
@Slf4j
@Component
public class InternalPathBlockFilter implements GlobalFilter, Ordered {

    private static final Set<String> BLOCKED_SEGMENTS = Set.of("internal", "actuator");
    private static final int MAX_DECODE = 3;

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        String rawPath = exchange.getRequest().getURI().getRawPath();
        if (isBlocked(rawPath)) {
            log.warn("내부 경로 접근 차단: {} {}", exchange.getRequest().getMethod(), rawPath);
            exchange.getResponse().setStatusCode(HttpStatus.NOT_FOUND);
            return exchange.getResponse().setComplete();
        }
        return chain.filter(exchange);
    }

    static boolean isBlocked(String rawPath) {
        if (rawPath == null) return false;
        for (String segment : normalizedSegments(rawPath)) {
            if (BLOCKED_SEGMENTS.contains(segment.toLowerCase(Locale.ROOT))) return true;
        }
        return false;
    }

    /** 이중 인코딩까지 풀고, 빈 세그먼트·"."·".."·";파라미터"를 정리한 세그먼트 목록 */
    private static Deque<String> normalizedSegments(String rawPath) {
        String path = rawPath;
        for (int i = 0; i < MAX_DECODE; i++) {
            String decoded = UriUtils.decode(path, StandardCharsets.UTF_8);
            if (decoded.equals(path)) break;
            path = decoded;
        }
        Deque<String> segments = new ArrayDeque<>();
        for (String segment : path.replace('\\', '/').split("/")) {
            int semicolon = segment.indexOf(';');
            if (semicolon >= 0) segment = segment.substring(0, semicolon);
            if (segment.isEmpty() || segment.equals(".")) continue;
            if (segment.equals("..")) {
                segments.pollLast();
                continue;
            }
            segments.addLast(segment);
        }
        return segments;
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE;
    }
}
