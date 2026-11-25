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
    void onlyOneRequestProbesRedisWhileTheBreakerRecovers() throws Exception {
        var entered = new java.util.concurrent.CountDownLatch(1);
        var finish = new java.util.concurrent.CompletableFuture<Void>();
        RateLimiter recovering = key -> {
            if (primaryCalls.incrementAndGet() == 1) {
                throw new IllegalStateException("redis down");
            }
            entered.countDown();
            finish.join();
            return RateLimitDecision.allow(41);
        };
        var breaker = new FallbackRateLimiter("user", recovering, local, clock, Duration.ofSeconds(5), name -> { });
        breaker.tryAcquire("k");
        now = now.plusSeconds(5);
        try (var callers = java.util.concurrent.Executors.newFixedThreadPool(8)) {
            var probe = callers.submit(() -> breaker.tryAcquire("probe"));
            try {
                assertThat(entered.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                var queued = new ArrayList<java.util.concurrent.Future<RateLimitDecision>>();
                for (int i = 0; i < 7; i++) {
                    queued.add(callers.submit(() -> breaker.tryAcquire("k")));
                }
                for (var caller : queued) {
                    assertThat(caller.get(5, java.util.concurrent.TimeUnit.SECONDS).allowed()).isFalse();
                }
                assertThat(primaryCalls).hasValue(2);
            } finally {
                finish.complete(null);
            }
            assertThat(probe.get(5, java.util.concurrent.TimeUnit.SECONDS).allowed()).isTrue();
        }
        assertThat(breaker.tryAcquire("k").remaining()).isEqualTo(41);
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
