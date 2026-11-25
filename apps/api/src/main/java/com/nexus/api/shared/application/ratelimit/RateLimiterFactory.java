package com.nexus.api.shared.application.ratelimit;

import java.time.Duration;

/**
 * Creates limiters on the configured store (ROADMAP 7.2, ADR-036):
 * {@code nexus.rate-limit.store=local} (this process only) or {@code redis}
 * (shared by every instance, falling back to local while Redis is down).
 * {@code name} namespaces the keys and tags the metrics: one name per rule.
 */
public interface RateLimiterFactory {

    RateLimiter tokenBucket(String name, long capacity, double refillPerSecond);

    RateLimiter slidingWindow(String name, long limit, Duration window);
}
