package com.example.productservice.service;

import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

@Service
public class RedisService {

    private final RedisTemplate<String, String> redisTemplate;

    public RedisService(RedisTemplate<String, String> redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    public void setValues(String key, String value) {
        ValueOperations<String, String> values = redisTemplate.opsForValue();
        values.set(key, value);
    }

    /** 키가 없을 때만 저장(SET NX). 저장했으면 true, 이미 있으면 false. */
    public boolean setIfAbsent(String key, String value) {
        return Boolean.TRUE.equals(redisTemplate.opsForValue().setIfAbsent(key, value));
    }

    public Integer getValue(String key) {
        ValueOperations<String, String> values = redisTemplate.opsForValue();
        String value = values.get(key);
        if (value == null) return null;
        try {
            return Integer.parseInt(value); // String → Integer 변환
        } catch (NumberFormatException e) {
            throw new RuntimeException("Redis value error", e);
        }
    }

    public void decrement(String key, Integer value) {
        redisTemplate.opsForValue().decrement(key, value);
    }

    public void increment(String key, Integer value) {
        redisTemplate.opsForValue().increment(key, value);
    }

    /**
     * 패턴에 맞는 키 목록. KEYS는 키 전체를 한 번에 훑는 동안 Redis(싱글 스레드)를 막아
     * 그동안 주문의 재고 차감까지 멈추므로, 커서로 나눠 가져오는 SCAN을 쓴다.
     */
    public List<String> scanKeys(String pattern) {
        List<String> keys = new ArrayList<>();
        ScanOptions options = ScanOptions.scanOptions().match(pattern).count(500).build();
        try (Cursor<String> cursor = redisTemplate.scan(options)) {
            cursor.forEachRemaining(keys::add);
        }
        return keys;
    }

    public void setExpire(String key, long timeout, TimeUnit timeUnit) {
        redisTemplate.expire(key, timeout, timeUnit);
    }

    public void delete(String reservedKey) {
        redisTemplate.delete(reservedKey);
    }

    public Long executeScript(RedisScript<Long> script, List<String> keys, String... args) {
        return redisTemplate.execute(script, keys, (Object[]) args);
    }
}