package com.nexus.api.shared.application.ratelimit;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * Token bucket (ADR-035): up to {@code capacity} tokens, refilled at
 * {@code refillPerSecond}; each request takes one. Allows BURSTS up to the
 * capacity, then a steady rate - the natural model for "N per second with some
 * slack". O(1) memory per key.
 */
public final class TokenBucketRateLimiter implements RateLimiter {

    private record Bucket(double tokens, Instant lastRefill) {
    }

    private final double capacity;
    private final double refillPerSecond;
    private final Clock clock;
    private final KeyedState<Bucket> states;

    public TokenBucketRateLimiter(long capacity, double refillPerSecond, Clock clock, int maxKeys) {
        if (capacity < 1 || refillPerSecond <= 0) {
            throw new IllegalArgumentException("capacity >= 1 and refillPerSecond > 0");
        }
        this.capacity = capacity;
        this.refillPerSecond = refillPerSecond;
        this.clock = clock;
        this.states = new KeyedState<>(maxKeys);
    }

    @Override
    public RateLimitDecision tryAcquire(String key) {
        Instant now = clock.instant();
        RateLimitDecision decision = states.update(key, now,
                b -> refill(b, now) >= capacity,   // full again = indistinguishable from a new key
                (b, out) -> {
                    double tokens = b == null ? capacity : refill(b, now);
                    if (tokens >= 1) {
                        out[0] = RateLimitDecision.allow((long) Math.floor(tokens - 1));
                        return new Bucket(tokens - 1, now);
                    }
                    long waitMillis = (long) Math.ceil((1 - tokens) / refillPerSecond * 1000);
                    out[0] = RateLimitDecision.refuse(Duration.ofMillis(waitMillis));
                    return new Bucket(tokens, now);
                });
        return decision == null ? RateLimitDecision.allow(0) : decision;
    }

    private double refill(Bucket b, Instant now) {
        double elapsedSeconds = Duration.between(b.lastRefill(), now).toNanos() / 1e9;
        return Math.min(capacity, b.tokens() + Math.max(elapsedSeconds, 0) * refillPerSecond);
    }

    int trackedKeys() {
        return states.size();
    }
}
