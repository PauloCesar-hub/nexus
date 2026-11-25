package com.nexus.api.shared.infrastructure.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import com.nexus.api.shared.application.ratelimit.RateLimitDecision;
import com.nexus.api.shared.application.ratelimit.RateLimiter;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** ADR-036: while the store fails, limit per instance - never lift the limit, never refuse everything. */
class FallbackRateLimiterTest {

    private Instant now = Instant.parse("2026-11-24T10:00:00Z");
    private final Clock clock = new Clock() {
        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    };

    private final AtomicInteger primaryCalls = new AtomicInteger();
    private boolean primaryDown;
    private final RateLimiter primary = key -> {
        primaryCalls.incrementAndGet();
        if (primaryDown) {
            throw new IllegalStateException("redis down");
        }
        return RateLimitDecision.allow(41);
    };
    private final RateLimiter local = key -> RateLimitDecision.refuse(Duration.ofSeconds(7));
    private final List<String> fallbacks = new ArrayList<>();
    private final FallbackRateLimiter limiter =
            new FallbackRateLimiter("user", primary, local, clock, Duration.ofSeconds(5), fallbacks::add);

    @Test
    void usesTheStoreWhileItWorks() {
        assertThat(limiter.tryAcquire("k").remaining()).isEqualTo(41);
        assertThat(fallbacks).isEmpty();
    }

    @Test
    void aFailureAnswersFromTheLocalLimiterInsteadOfThrowing() {
        primaryDown = true;
        RateLimitDecision decision = limiter.tryAcquire("k");
        assertThat(decision.allowed()).isFalse();                 // the local limiter's answer, not "allow all"
        assertThat(decision.retryAfter()).isEqualTo(Duration.ofSeconds(7));
        assertThat(fallbacks).containsExactly("user");
    }

    @Test
    void afterAFailureTheStoreIsNotAskedAgainUntilTheBreakerCloses() {
        primaryDown = true;
        limiter.tryAcquire("k");
        for (int i = 0; i < 10; i++) {
            now = now.plusMillis(400);                             // up to 4 s later
            limiter.tryAcquire("k");
        }
        assertThat(primaryCalls).hasValue(1);                      // one timeout per interval, not per request
        assertThat(fallbacks).hasSize(11);

        primaryDown = false;
        now = now.plusSeconds(1);                                  // 5 s after the failure
        assertThat(limiter.tryAcquire("k").remaining()).isEqualTo(41);
        assertThat(primaryCalls).hasValue(2);
    }

    @Test
    void aStoreThatIsStillDownReopensTheBreaker() {
        primaryDown = true;
        limiter.tryAcquire("k");
        now = now.plusSeconds(5);
        limiter.tryAcquire("k");                                   // half-open probe, fails again
        now = now.plusSeconds(2);
        limiter.tryAcquire("k");
        assertThat(primaryCalls).hasValue(2);
    }
}
