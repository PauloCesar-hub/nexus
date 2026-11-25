package com.nexus.api.shared.application.ratelimit;

/**
 * Decides whether one more request for {@code key} may proceed (ROADMAP 7.1,
 * ADR-035). Implementations are thread-safe and atomic per key: N concurrent
 * callers never get more than the limit between them.
 */
public interface RateLimiter {

    RateLimitDecision tryAcquire(String key);
}
