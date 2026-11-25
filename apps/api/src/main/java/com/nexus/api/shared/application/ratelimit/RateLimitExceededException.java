package com.nexus.api.shared.application.ratelimit;

import java.time.Duration;

/**
 * A limit checked deep in a request (the per-tenant one, ADR-036) refused it
 * -> 429 {@code rate_limited} with {@code Retry-After}. Thrown inside the
 * request's transaction on purpose: nothing it did so far may commit.
 */
public class RateLimitExceededException extends RuntimeException {

    private final transient Duration retryAfter;

    public RateLimitExceededException(Duration retryAfter) {
        super("rate limited", null, false, false);
        this.retryAfter = retryAfter;
    }

    public Duration retryAfter() {
        return retryAfter;
    }
}
