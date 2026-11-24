package com.nexus.api.shared.infrastructure.messaging;

import com.nexus.api.shared.application.cache.CacheInvalidationBus;
import com.nexus.api.shared.application.cache.Caches;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

/**
 * Cross-instance cache invalidation over Redis Pub/Sub, channel
 * {@value #CHANNEL} (ADR-033). EVERY instance subscribes, whatever its role:
 * workers read through caches too (outbox consumers check access). Best
 * effort - a lost message leaves another instance stale for at most the TTL.
 */
@Configuration
@ConditionalOnProperty(name = "nexus.cache.invalidation", havingValue = "redis")
public class RedisCacheInvalidationBus {

    public static final String CHANNEL = "nexus:cache-invalidate";

    private static final Logger log = LoggerFactory.getLogger(RedisCacheInvalidationBus.class);

    @Bean
    CacheInvalidationBus redisCacheInvalidation(StringRedisTemplate redis) {
        return (cache, key) -> {
            try {
                redis.convertAndSend(CHANNEL, cache + "\n" + key);
            } catch (RuntimeException failure) {
                log.warn("cache invalidation broadcast lost ({}): other instances stale up to the TTL",
                        failure.getClass().getSimpleName());
            }
        };
    }

    @Bean
    RedisMessageListenerContainer cacheInvalidationListener(RedisConnectionFactory connections,
                                                            ObjectProvider<Caches> caches) {
        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        container.setConnectionFactory(connections);
        container.addMessageListener((message, pattern) -> {
            String[] parts = new String(message.getBody(), java.nio.charset.StandardCharsets.UTF_8).split("\n", 2);
            if (parts.length == 2) {
                try {
                    caches.getObject().evictFromRemote(parts[0], parts[1]);
                } catch (RuntimeException unreadable) {
                    log.warn("cache invalidation ignored: {}", unreadable.getClass().getSimpleName());
                }
            }
        }, new ChannelTopic(CHANNEL));
        return container;
    }
}
