package com.example.productservice.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.script.RedisScript;

/**
 * 재고 Lua 스크립트를 파일(resources/scripts)에서 한 번만 읽어 빈으로 둔다.
 * RedisTemplate은 스크립트의 SHA1로 EVALSHA를 먼저 시도하므로 매번 스크립트 본문을 보내지 않는다.
 */
@Configuration
public class StockScriptConfig {

    @Bean
    public RedisScript<Long> stockDecreaseScript() {
        return RedisScript.of(new ClassPathResource("scripts/stock-decrease.lua"), Long.class);
    }

    @Bean
    public RedisScript<Long> stockDecreaseAllScript() {
        return RedisScript.of(new ClassPathResource("scripts/stock-decrease-all.lua"), Long.class);
    }

    @Bean
    public RedisScript<Long> stockIncreaseScript() {
        return RedisScript.of(new ClassPathResource("scripts/stock-increase.lua"), Long.class);
    }
}
