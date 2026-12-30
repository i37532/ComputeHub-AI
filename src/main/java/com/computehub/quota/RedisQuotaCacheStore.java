package com.computehub.quota;

import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "computehub.infra.mode", havingValue = "real")
public class RedisQuotaCacheStore implements QuotaCacheStore {

    private final StringRedisTemplate redisTemplate;

    @Override
    public Optional<String> get(String key) {
        return Optional.ofNullable(redisTemplate.opsForValue().get(key));
    }

    @Override
    public void set(String key, String value, long ttlSeconds) {
        // 增加 0~30s 随机抖动防缓存雪崩
        long jitter = ttlSeconds > 30 ? ThreadLocalRandom.current().nextLong(0, 30) : 0;
        redisTemplate.opsForValue().set(key, value, Duration.ofSeconds(ttlSeconds + jitter));
    }

    @Override
    public void delete(String key) {
        redisTemplate.delete(key);
    }

    @Override
    public void publishEvict(String channel, String packageIdKey) {
        redisTemplate.convertAndSend(channel, packageIdKey);
    }
}
