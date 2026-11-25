package com.nexus.api.shared.application.ratelimit;

import java.time.Duration;

/**
 * The answer of a {@link RateLimiter} (ADR-035).
 *
 * @param allowed    whether this request may proceed
 * @param remaining  how many more would be allowed right now (best effort, for headers)
 * @param retryAfter when refused: how long until a request would be allowed; ZERO when allowed
 */
public record RateLimitDecision(boolean allowed, long remaining, Duration retryAfter) {

    public static RateLimitDecision allow(long remaining) {
        return new RateLimitDecision(true, Math.max(remaining, 0), Duration.ZERO);
    }

    public static RateLimitDecision refuse(Duration retryAfter) {
        return new RateLimitDecision(false, 0, retryAfter.isNegative() || retryAfter.isZero()
                ? Duration.ofMillis(1) : retryAfter);
    }
}
