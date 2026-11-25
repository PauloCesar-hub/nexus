package com.nexus.api.shared.infrastructure.ratelimit;

import com.nexus.api.shared.application.ratelimit.RateLimitDecision;
import com.nexus.api.shared.application.ratelimit.RateLimiter;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;

/** {@code nexus.ratelimit.decisions{limiter, outcome}} - never tagged by key (unbounded cardinality). */
final class MeteredRateLimiter implements RateLimiter {

    private final RateLimiter delegate;
    private final Counter allowed;
    private final Counter refused;

    MeteredRateLimiter(String name, RateLimiter delegate, MeterRegistry meters) {
        this.delegate = delegate;
        this.allowed = meters.counter("nexus.ratelimit.decisions", "limiter", name, "outcome", "allowed");
        this.refused = meters.counter("nexus.ratelimit.decisions", "limiter", name, "outcome", "refused");
    }

    @Override
    public RateLimitDecision tryAcquire(String key) {
        RateLimitDecision decision = delegate.tryAcquire(key);
        (decision.allowed() ? allowed : refused).increment();
        return decision;
    }
}
