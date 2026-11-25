package com.nexus.api.shared.infrastructure.ratelimit;

import com.nexus.api.shared.application.ratelimit.RateLimitDecision;
import com.nexus.api.shared.application.ratelimit.RateLimiter;
import java.time.Duration;
import java.util.List;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

/**
 * A limiter shared by every instance (ROADMAP 7.2, ADR-036): one Lua script
 * per decision, so read-modify-write is atomic in Redis - no lock, no race
 * between instances. One hash per key (cluster-safe: a script touches only
 * the key it is given), expiring when it would be indistinguishable from a
 * fresh key. Time comes from Redis {@code TIME}, never from this JVM.
 *
 * <p>Failures propagate: {@link FallbackRateLimiter} decides what to do.
 */
final class RedisRateLimiter implements RateLimiter {

    @SuppressWarnings("rawtypes")
    private static final RedisScript<List> TOKEN_BUCKET =
            RedisScript.of(new ClassPathResource("ratelimit/token_bucket.lua"), List.class);
    @SuppressWarnings("rawtypes")
    private static final RedisScript<List> SLIDING_WINDOW =
            RedisScript.of(new ClassPathResource("ratelimit/sliding_window.lua"), List.class);

    @SuppressWarnings("rawtypes")
    private final RedisScript<List> script;
    private final StringRedisTemplate redis;
    private final String prefix;
    private final String[] args;

    @SuppressWarnings("rawtypes")
    private RedisRateLimiter(RedisScript<List> script, StringRedisTemplate redis, String name, String... args) {
        this.script = script;
        this.redis = redis;
        this.prefix = "nexus:rl:" + name + ":";
        this.args = args;
    }

    static RedisRateLimiter tokenBucket(StringRedisTemplate redis, String name, long capacity, double refillPerSecond) {
        return new RedisRateLimiter(TOKEN_BUCKET, redis, name,
                Long.toString(capacity), Double.toString(refillPerSecond / 1000.0));
    }

    static RedisRateLimiter slidingWindow(StringRedisTemplate redis, String name, long limit, Duration window) {
        return new RedisRateLimiter(SLIDING_WINDOW, redis, name,
                Long.toString(limit), Long.toString(window.toMillis()));
    }

    @Override
    public RateLimitDecision tryAcquire(String key) {
        List<?> reply = redis.execute(script, List.of(prefix + key), (Object[]) args);
        if (reply == null || reply.size() != 3) {
            throw new IllegalStateException("unexpected rate limit script reply");
        }
        boolean allowed = ((Number) reply.get(0)).longValue() == 1;
        return allowed
                ? RateLimitDecision.allow(((Number) reply.get(1)).longValue())
                : RateLimitDecision.refuse(Duration.ofMillis(((Number) reply.get(2)).longValue()));
    }
}
