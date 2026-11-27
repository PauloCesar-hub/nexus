package com.nexus.api.shared.infrastructure.messaging;

import com.nexus.api.shared.application.cache.CacheInvalidationBus;
import com.nexus.api.shared.application.cache.Caches;
import io.micrometer.core.instrument.MeterRegistry;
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
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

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

    /**
     * Never on the committing thread (chaos F2, ADR-066): {@code afterCommit} still holds the
     * transaction's pooled connection, and a hung Redis would hold it for the 2 s timeout. A
     * dropped broadcast leaves other instances stale up to the TTL, the documented degraded mode.
     */
    @Bean(destroyMethod = "destroy")
    BestEffortRedisPublisher cacheInvalidationPublisher(StringRedisTemplate redis, MeterRegistry meters) {
        return new BestEffortRedisPublisher("cache-invalidation-publish", redis, meters);
    }

    @Bean
    CacheInvalidationBus redisCacheInvalidation(BestEffortRedisPublisher cacheInvalidationPublisher) {
        return (cache, key) -> cacheInvalidationPublisher.publish(CHANNEL, cache + "\n" + key);
    }

    /** One thread, bounded queue (ADR-064): never a thread per message. */
    @Bean
    ThreadPoolTaskExecutor cacheInvalidationExecutor(MeterRegistry meters) {
        return PubSubListenerExecutors.bounded("cache-invalidation", 10_000, meters);
    }

    @Bean
    RedisMessageListenerContainer cacheInvalidationListener(RedisConnectionFactory connections,
                                                            ObjectProvider<Caches> caches,
                                                            ThreadPoolTaskExecutor cacheInvalidationExecutor) {
        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        container.setConnectionFactory(connections);
        container.setTaskExecutor(cacheInvalidationExecutor);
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
