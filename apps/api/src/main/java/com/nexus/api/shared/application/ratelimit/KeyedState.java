package com.nexus.api.shared.application.ratelimit;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiFunction;
import java.util.function.Predicate;

/**
 * Per-key state shared by the in-memory limiters (ADR-035): atomic updates
 * ({@link ConcurrentHashMap#compute} locks one key, never the whole map) and
 * bounded memory. Idle keys are swept at most once per second (a sweep is a
 * full scan: sweeping every N calls made each call pay O(keys/N) - measured,
 * see docs/learning/rate-limiting.md), and when the table is full. Past
 * {@code maxKeys} a NEW key is let through (fail-open) rather than refused:
 * refusing would let someone with many keys (e.g. IPs) lock everyone out.
 */
final class KeyedState<S> {

    private static final long SWEEP_INTERVAL_MILLIS = 1_000;

    private final Map<String, S> states = new ConcurrentHashMap<>();
    private final AtomicLong nextSweep = new AtomicLong(Long.MIN_VALUE);
    private final int maxKeys;

    KeyedState(int maxKeys) {
        this.maxKeys = maxKeys;
    }

    /** Null = the table is full and this key is new: caller should allow (fail-open). */
    RateLimitDecision update(String key, Instant now, Predicate<S> idle, BiFunction<S, RateLimitDecision[], S> step) {
        long nowMillis = now.toEpochMilli();
        long due = nextSweep.get();
        if (nowMillis >= due && nextSweep.compareAndSet(due, nowMillis + SWEEP_INTERVAL_MILLIS)) {
            states.values().removeIf(idle);   // one thread per interval; the others go on
        }
        if (!states.containsKey(key) && states.size() >= maxKeys) {
            states.values().removeIf(idle);
            if (states.size() >= maxKeys) {
                return null;
            }
        }
        RateLimitDecision[] out = new RateLimitDecision[1];
        states.compute(key, (k, s) -> step.apply(s, out));
        return out[0];
    }

    int size() {
        return states.size();
    }
}
