package com.nexus.api.realtime.infrastructure.messaging;

import com.nexus.api.shared.config.RuntimeRoles;
import com.nexus.api.shared.infrastructure.messaging.PubSubListenerExecutors;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import tools.jackson.databind.json.JsonMapper;

/**
 * With {@code nexus.realtime.fanout=redis} (ADR-032), every instance holding
 * sockets (role {@code api}) subscribes to {@value StompRealtimePublisher#CHANNEL}
 * and delivers what any instance published to its own STOMP sessions.
 * Worker-only instances publish but do not subscribe - they have no sockets.
 */
@Configuration
@ConditionalOnProperty(name = "nexus.realtime.fanout", havingValue = "redis")
public class RedisFanoutConfig {

    private static final Logger log = LoggerFactory.getLogger(RedisFanoutConfig.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** One thread, bounded queue (ADR-064): never a thread per message. Realtime is best effort. */
    @Bean
    ThreadPoolTaskExecutor realtimeFanoutExecutor(MeterRegistry meters) {
        return PubSubListenerExecutors.bounded("realtime-fanout", 10_000, meters);
    }

    @Bean
    RedisMessageListenerContainer realtimeFanout(RedisConnectionFactory connections, LocalStompDelivery local,
                                                 RuntimeRoles roles, ThreadPoolTaskExecutor realtimeFanoutExecutor) {
        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        container.setConnectionFactory(connections);
        container.setTaskExecutor(realtimeFanoutExecutor);
        if (roles.api()) {
            container.addMessageListener((message, pattern) -> {
                try {
                    local.deliver(JSON.readValue(message.getBody(), RealtimeEnvelope.class));
                } catch (RuntimeException unreadable) {
                    log.warn("realtime: dropped an unreadable fan-out message ({})",
                            unreadable.getClass().getSimpleName());
                }
            }, new ChannelTopic(StompRealtimePublisher.CHANNEL));
        }
        return container;
    }
}
