package com.computehub.quota;

import com.computehub.config.ComputeHubProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

import java.nio.charset.StandardCharsets;

/**
 * 生产/real 模式：订阅 Redis Pub/Sub 广播，收到变更通知后立刻失效本机 Caffeine L1 缓存。
 */
@Slf4j
@Configuration
@ConditionalOnProperty(name = "computehub.infra.mode", havingValue = "real")
public class RedisCacheEvictConfig {

    @Bean
    public RedisMessageListenerContainer cacheEvictListenerContainer(
            RedisConnectionFactory connectionFactory,
            QuotaPackageCacheService cacheService,
            ComputeHubProperties properties) {
        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        container.setConnectionFactory(connectionFactory);
        String channel = properties.getQuota().getCacheEvictChannel();
        container.addMessageListener((message, pattern) -> {
            String pkgIdStr = new String(message.getBody(), StandardCharsets.UTF_8);
            try {
                cacheService.invalidateLocal(Long.parseLong(pkgIdStr.trim()));
                log.debug("Invalidated L1 cache via Redis Pub/Sub pkgId={}", pkgIdStr);
            } catch (NumberFormatException ignored) {
                log.warn("Invalid cache evict message payload={}", pkgIdStr);
            }
        }, new ChannelTopic(channel));
        return container;
    }
}
