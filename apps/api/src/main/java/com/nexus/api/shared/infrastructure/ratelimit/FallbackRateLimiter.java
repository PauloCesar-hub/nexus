package com.nexus.api.shared.infrastructure.ratelimit;

import com.nexus.api.shared.application.ratelimit.RateLimitDecision;
import com.nexus.api.shared.application.ratelimit.RateLimiter;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Redis first; while Redis fails, the in-memory limiter (ADR-036). Neither
 * fail-open (an outage would lift every limit - exactly when someone may be
 * causing it) nor fail-closed (an outage of a non-critical dependency would
 * take the API down). Degraded = limits per instance, i.e. N instances allow
 * up to N x the limit until Redis is back.
 *
 * <p>A circuit breaker: after one failure Redis is not asked again for
 * {@code openFor}, so a hung Redis costs one timeout per interval per
 * instance, not one per request.
 */
final class FallbackRateLimiter implements RateLimiter {

    private static final Logger log = LoggerFactory.getLogger(FallbackRateLimiter.class);

    private final String name;
    private final RateLimiter primary;
    private final RateLimiter fallback;
    private final Clock clock;
    private final Duration openFor;
    private final Consumer<String> onFallback;
    private final AtomicReference<Instant> openUntil = new AtomicReference<>(Instant.MIN);

    FallbackRateLimiter(String name, RateLimiter primary, RateLimiter fallback, Clock clock, Duration openFor,
                        Consumer<String> onFallback) {
        this.name = name;
        this.primary = primary;
        this.fallback = fallback;
        this.clock = clock;
        this.openFor = openFor;
        this.onFallback = onFallback;
    }

    @Override
    public RateLimitDecision tryAcquire(String key) {
        Instant until = openUntil.get();
        if (clock.instant().isBefore(until)) {
            onFallback.accept(name);
            return fallback.tryAcquire(key);
        }
        try {
            return primary.tryAcquire(key);
        } catch (RuntimeException failure) {
            if (openUntil.compareAndSet(until, clock.instant().plus(openFor))) {
                log.warn("rate limit '{}': store unavailable ({}), limiting per instance for {}",
                        name, failure.getClass().getSimpleName(), openFor);
            }
            onFallback.accept(name);
            return fallback.tryAcquire(key);
        }
    }
}
