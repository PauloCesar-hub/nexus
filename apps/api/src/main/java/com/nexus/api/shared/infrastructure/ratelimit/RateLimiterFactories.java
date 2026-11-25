package com.nexus.api.shared.infrastructure.ratelimit;

import com.nexus.api.shared.application.ratelimit.RateLimiter;
import com.nexus.api.shared.application.ratelimit.RateLimiterFactory;
import com.nexus.api.shared.application.ratelimit.SlidingWindowRateLimiter;
import com.nexus.api.shared.application.ratelimit.TokenBucketRateLimiter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * {@code nexus.rate-limit.store} (ADR-036): {@code local} or {@code redis}.
 * Defaults to {@code nexus.realtime.fanout} - the same rule as realtime and
 * cache invalidation: more than one process needs redis, or every instance
 * grants the full limit on its own.
 */
@Configuration
public class RateLimiterFactories {

    static final int MAX_LOCAL_KEYS = 100_000;
    static final Duration BREAKER_OPEN = Duration.ofSeconds(5);

    @Bean
    RateLimiterFactory rateLimiterFactory(@Value("${nexus.rate-limit.store:local}") String store,
                                          ObjectProvider<StringRedisTemplate> redis, MeterRegistry meters) {
        Clock clock = Clock.systemUTC();
        boolean useRedis = switch (store) {
            case "local" -> false;
            case "redis" -> true;
            default -> throw new IllegalStateException("nexus.rate-limit.store must be local or redis");
        };
        StringRedisTemplate template = useRedis ? redis.getObject() : null;
        return new RateLimiterFactory() {
            @Override
            public RateLimiter tokenBucket(String name, long capacity, double refillPerSecond) {
                RateLimiter local = new TokenBucketRateLimiter(capacity, refillPerSecond, clock, MAX_LOCAL_KEYS);
                return decorate(name, local, template == null ? null
                        : RedisRateLimiter.tokenBucket(template, name, capacity, refillPerSecond));
            }

            @Override
            public RateLimiter slidingWindow(String name, long limit, Duration window) {
                RateLimiter local = new SlidingWindowRateLimiter(limit, window, clock, MAX_LOCAL_KEYS);
                return decorate(name, local, template == null ? null
                        : RedisRateLimiter.slidingWindow(template, name, limit, window));
            }

            private RateLimiter decorate(String name, RateLimiter local, RateLimiter remote) {
                RateLimiter limiter = remote == null ? local : new FallbackRateLimiter(name, remote, local, clock,
                        BREAKER_OPEN, n -> meters.counter("nexus.ratelimit.fallback", "limiter", n).increment());
                return new MeteredRateLimiter(name, limiter, meters);
            }
        };
    }
}
