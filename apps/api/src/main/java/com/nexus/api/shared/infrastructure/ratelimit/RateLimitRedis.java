package com.nexus.api.shared.infrastructure.ratelimit;

import io.lettuce.core.ClientOptions;
import io.lettuce.core.SocketOptions;
import io.lettuce.core.TimeoutOptions;
import java.time.Duration;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * The rate limiters' OWN Redis connection, with a short timeout (ROADMAP 13.4, ADR-066).
 *
 * <p>Chaos finding F1: with Redis dead or hung, the API answered nothing for about 4 s. Every
 * request in flight before the breaker ({@link FallbackRateLimiter}) opened waited for the shared
 * connection's 2 s command timeout twice, once per user limit and once per tenant limit. The tenant
 * limit waits inside {@code OrganizationAccessService}'s transaction, so it held a pooled database
 * connection meanwhile.
 *
 * <p>A rate decision that takes longer than {@code nexus.rate-limit.redis-timeout} (250 ms) is not
 * worth waiting for. The breaker falls back to per-instance limits (ADR-036). While the connection
 * is down, commands are REJECTED at once instead of queued until the timeout: a dead Redis opens
 * the breaker immediately.
 *
 * <p>This is not a {@code RedisConnectionFactory} bean: a second one would make Spring Boot's
 * auto-configured factory back off, and with it realtime and cache invalidation.
 */
final class RateLimitRedis implements DisposableBean {

    private final LettuceConnectionFactory connections;
    private final StringRedisTemplate template;

    RateLimitRedis(LettuceConnectionFactory shared, Duration timeout) {
        RedisStandaloneConfiguration target = shared.getStandaloneConfiguration();
        ClientOptions.Builder options = ClientOptions.builder()
                .disconnectedBehavior(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS)
                .socketOptions(SocketOptions.builder().connectTimeout(timeout).build())
                .timeoutOptions(TimeoutOptions.enabled(timeout));
        // The authorities the shared connection trusts (ADR-072). Without them, a private CA works for
        // everything except the rate limits, which then silently count per instance.
        shared.getClientConfiguration().getClientOptions().map(ClientOptions::getSslOptions)
                .ifPresent(options::sslOptions);
        LettuceClientConfiguration.LettuceClientConfigurationBuilder client = LettuceClientConfiguration.builder()
                .commandTimeout(timeout)
                .shutdownTimeout(Duration.ZERO)
                .clientOptions(options.build());
        if (shared.isUseSsl()) {
            client.useSsl();
        }
        this.connections = new LettuceConnectionFactory(target, client.build());
        this.connections.afterPropertiesSet();
        this.connections.start();
        this.template = new StringRedisTemplate(connections);
    }

    StringRedisTemplate template() {
        return template;
    }

    Duration commandTimeout() {
        return connections.getClientConfiguration().getCommandTimeout();
    }

    @Override
    public void destroy() {
        connections.destroy();
    }
}
