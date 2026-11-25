package com.nexus.api.shared.application.ratelimit;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * Fixed window (ADR-035): at most {@code limit} per {@code window}, the window
 * starting at a key's first request. O(1) memory per key, the cheapest - and
 * its known flaw: {@code limit} at the end of one window plus {@code limit} at
 * the start of the next = 2x the limit within a short span (tested).
 */
public final class FixedWindowRateLimiter implements RateLimiter {

    private record Window(Instant start, long count) {
    }

    private final long limit;
    private final Duration window;
    private final Clock clock;
    private final KeyedState<Window> states;

    public FixedWindowRateLimiter(long limit, Duration window, Clock clock, int maxKeys) {
        this.limit = limit;
        this.window = window;
        this.clock = clock;
        this.states = new KeyedState<>(maxKeys);
    }

    @Override
    public RateLimitDecision tryAcquire(String key) {
        Instant now = clock.instant();
        RateLimitDecision decision = states.update(key, now,
                w -> !now.isBefore(w.start().plus(window)),
                (w, out) -> {
                    Window current = w == null || !now.isBefore(w.start().plus(window)) ? new Window(now, 0) : w;
                    if (current.count() < limit) {
                        out[0] = RateLimitDecision.allow(limit - current.count() - 1);
                        return new Window(current.start(), current.count() + 1);
                    }
                    out[0] = RateLimitDecision.refuse(Duration.between(now, current.start().plus(window)));
                    return current;
                });
        return decision == null ? RateLimitDecision.allow(0) : decision;
    }

    int trackedKeys() {
        return states.size();
    }
}
