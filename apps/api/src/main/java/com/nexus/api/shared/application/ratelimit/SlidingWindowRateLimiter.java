package com.nexus.api.shared.application.ratelimit;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * Sliding window, weighted-counter variant (ADR-035). Windows are aligned to
 * the clock; the estimate for "the last {@code window}" is
 * {@code current + previous * (1 - elapsedFractionOfCurrent)}. O(1) memory per
 * key and no 2x burst at the boundary. It is an APPROXIMATION: it assumes the
 * previous window's requests were spread evenly. The exact variant (a log of
 * timestamps per key) costs O(limit) memory per key - compared in the learning
 * note.
 */
public final class SlidingWindowRateLimiter implements RateLimiter {

    private record Counts(long windowIndex, long current, long previous) {
    }

    private final long limit;
    private final Duration window;
    private final Clock clock;
    private final KeyedState<Counts> states;

    public SlidingWindowRateLimiter(long limit, Duration window, Clock clock, int maxKeys) {
        this.limit = limit;
        this.window = window;
        this.clock = clock;
        this.states = new KeyedState<>(maxKeys);
    }

    @Override
    public RateLimitDecision tryAcquire(String key) {
        Instant now = clock.instant();
        long windowMillis = window.toMillis();
        long index = now.toEpochMilli() / windowMillis;
        double elapsed = (now.toEpochMilli() % windowMillis) / (double) windowMillis;
        RateLimitDecision decision = states.update(key, now,
                c -> index - c.windowIndex() >= 2,
                (c, out) -> {
                    Counts counts = roll(c, index);
                    double estimate = counts.current() + counts.previous() * (1 - elapsed);
                    if (estimate + 1 <= limit) {
                        out[0] = RateLimitDecision.allow((long) Math.floor(limit - estimate - 1));
                        return new Counts(index, counts.current() + 1, counts.previous());
                    }
                    out[0] = RateLimitDecision.refuse(retryAfter(counts, elapsed, windowMillis));
                    return counts;
                });
        return decision == null ? RateLimitDecision.allow(0) : decision;
    }

    private static Counts roll(Counts c, long index) {
        if (c == null || index - c.windowIndex() >= 2) {
            return new Counts(index, 0, 0);
        }
        if (index - c.windowIndex() == 1) {
            return new Counts(index, 0, c.current());
        }
        return c;
    }

    /** When will the weighted estimate drop below the limit? (the previous window's weight decays linearly) */
    private Duration retryAfter(Counts counts, double elapsed, long windowMillis) {
        if (counts.previous() > 0) {
            double neededFraction = 1 - (limit - 1 - counts.current()) / (double) counts.previous();
            if (neededFraction > elapsed && neededFraction <= 1) {
                return Duration.ofMillis((long) Math.ceil((neededFraction - elapsed) * windowMillis));
            }
        }
        return Duration.ofMillis((long) Math.ceil((1 - elapsed) * windowMillis));   // next window at the latest
    }

    int trackedKeys() {
        return states.size();
    }
}
