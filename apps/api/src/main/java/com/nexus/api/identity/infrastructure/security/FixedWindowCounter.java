package com.nexus.api.identity.infrastructure.security;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.OptionalLong;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Minimal in-memory fixed-window counter for {@link AuthRateLimitFilter}
 * (ADR-023). Per instance only - the distributed limiter and the comparison
 * of algorithms are ROADMAP Phase 7 and will replace this.
 *
 * <p>Bounded memory: expired windows are evicted periodically; past
 * {@code maxKeys} live keys a NEW key is let through (fail-open, logged) -
 * refusing would let an attacker with many addresses lock everyone else out,
 * and the per-account throttle in Postgres still protects the accounts.
 */
final class FixedWindowCounter {

    private static final Logger log = LoggerFactory.getLogger(FixedWindowCounter.class);

    private record Window(Instant start, AtomicInteger count) {
    }

    private final Map<String, Window> windows = new ConcurrentHashMap<>();
    private final AtomicLong calls = new AtomicLong();
    private final int maxKeys;

    FixedWindowCounter(int maxKeys) {
        this.maxKeys = maxKeys;
    }

    /** Empty = allowed. Present = rejected, with the seconds until the window ends (>= 1). */
    OptionalLong acquire(String key, int limit, Duration window, Instant now) {
        if (calls.incrementAndGet() % 1024 == 0) {
            evictExpired(window, now);
        }
        if (!windows.containsKey(key) && windows.size() >= maxKeys) {
            evictExpired(window, now);
            if (windows.size() >= maxKeys) {
                log.warn("rate limiter full ({} keys): letting a new key through", windows.size());
                return OptionalLong.empty();
            }
        }
        Window current = windows.compute(key, (k, w) ->
                w == null || !now.isBefore(w.start().plus(window)) ? new Window(now, new AtomicInteger()) : w);
        if (current.count().incrementAndGet() <= limit) {
            return OptionalLong.empty();
        }
        long seconds = Duration.between(now, current.start().plus(window)).toSeconds();
        return OptionalLong.of(Math.max(seconds, 1));
    }

    private void evictExpired(Duration window, Instant now) {
        windows.entrySet().removeIf(e -> !now.isBefore(e.getValue().start().plus(window)));
    }

    int size() {
        return windows.size();
    }
}
