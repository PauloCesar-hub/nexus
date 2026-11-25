package com.nexus.api.shared.application.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Function;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** ROADMAP 7.1 / ADR-035: the behaviour that distinguishes the three algorithms. */
class RateLimiterAlgorithmsTest {

    /** Aligned to a whole minute so clock-aligned windows start at t=0. */
    private static final Instant T0 = Instant.parse("2026-11-24T10:00:00Z");
    private static final Duration MINUTE = Duration.ofMinutes(1);

    private final MutableClock clock = new MutableClock(T0);

    private static long allowedOf(RateLimiter limiter, String key, int attempts) {
        long allowed = 0;
        for (int i = 0; i < attempts; i++) {
            if (limiter.tryAcquire(key).allowed()) {
                allowed++;
            }
        }
        return allowed;
    }

    @Nested
    class FixedWindow {

        @Test
        void allowsTheLimitThenRefusesUntilTheWindowEnds() {
            var limiter = new FixedWindowRateLimiter(3, MINUTE, clock, 100);
            assertThat(limiter.tryAcquire("k").remaining()).isEqualTo(2);
            assertThat(limiter.tryAcquire("k").remaining()).isEqualTo(1);
            assertThat(limiter.tryAcquire("k").remaining()).isZero();

            clock.advance(Duration.ofSeconds(20));
            RateLimitDecision refused = limiter.tryAcquire("k");
            assertThat(refused.allowed()).isFalse();
            assertThat(refused.retryAfter()).isEqualTo(Duration.ofSeconds(40));

            clock.advance(Duration.ofSeconds(40));
            assertThat(limiter.tryAcquire("k").allowed()).isTrue();
        }

        @Test
        void hasTheBoundaryBurstFlaw() {
            var limiter = new FixedWindowRateLimiter(10, MINUTE, clock, 100);
            limiter.tryAcquire("k");                          // window starts at t=0
            clock.advance(Duration.ofSeconds(59));
            long beforeBoundary = allowedOf(limiter, "k", 20);
            clock.advance(Duration.ofSeconds(1));
            long afterBoundary = allowedOf(limiter, "k", 20);
            // 9 + 10 = 19 requests within ~1 second, for a limit of 10/min.
            assertThat(beforeBoundary).isEqualTo(9);
            assertThat(afterBoundary).isEqualTo(10);
        }

        @Test
        void keysAreIndependent() {
            var limiter = new FixedWindowRateLimiter(1, MINUTE, clock, 100);
            assertThat(limiter.tryAcquire("a").allowed()).isTrue();
            assertThat(limiter.tryAcquire("a").allowed()).isFalse();
            assertThat(limiter.tryAcquire("b").allowed()).isTrue();
        }
    }

    @Nested
    class SlidingWindow {

        @Test
        void smoothsTheBoundaryBurst() {
            var limiter = new SlidingWindowRateLimiter(10, MINUTE, clock, 100);
            clock.advance(Duration.ofSeconds(59));
            assertThat(allowedOf(limiter, "k", 20)).isEqualTo(10);
            clock.advance(Duration.ofSeconds(1));             // new window, previous weighs 100%
            assertThat(allowedOf(limiter, "k", 20)).isZero();
        }

        @Test
        void thePreviousWindowWeighsLessAsTimePasses() {
            var limiter = new SlidingWindowRateLimiter(10, MINUTE, clock, 100);
            assertThat(allowedOf(limiter, "k", 10)).isEqualTo(10);
            clock.advance(Duration.ofSeconds(90));            // 50% into the next window: 10 * 0.5 = 5 left
            assertThat(allowedOf(limiter, "k", 20)).isEqualTo(5);
        }

        @Test
        void retryAfterPointsToWhenTheEstimateDropsBelowTheLimit() {
            var limiter = new SlidingWindowRateLimiter(10, MINUTE, clock, 100);
            allowedOf(limiter, "k", 10);
            clock.advance(Duration.ofSeconds(60));            // start of next window: estimate 10
            RateLimitDecision refused = limiter.tryAcquire("k");
            assertThat(refused.allowed()).isFalse();
            // needs previous * (1 - t) <= 9 -> t >= 0.1 -> 6 s
            assertThat(refused.retryAfter()).isEqualTo(Duration.ofSeconds(6));
            clock.advance(Duration.ofSeconds(6));
            assertThat(limiter.tryAcquire("k").allowed()).isTrue();
        }

        @Test
        void forgetsAfterTwoIdleWindows() {
            var limiter = new SlidingWindowRateLimiter(5, MINUTE, clock, 100);
            allowedOf(limiter, "k", 5);
            clock.advance(Duration.ofMinutes(2));
            assertThat(allowedOf(limiter, "k", 10)).isEqualTo(5);
        }

        @Test
        void whenTheCurrentWindowIsFullRetryAfterIsAtLeastTheNextWindow() {
            var limiter = new SlidingWindowRateLimiter(3, MINUTE, clock, 100);
            clock.advance(Duration.ofSeconds(15));
            allowedOf(limiter, "k", 3);
            RateLimitDecision refused = limiter.tryAcquire("k");
            assertThat(refused.allowed()).isFalse();
            assertThat(refused.retryAfter()).isEqualTo(Duration.ofSeconds(45));
        }
    }

    @Nested
    class TokenBucket {

        @Test
        void allowsABurstUpToCapacityThenTheRefillRate() {
            var limiter = new TokenBucketRateLimiter(5, 1.0, clock, 100);
            assertThat(allowedOf(limiter, "k", 10)).isEqualTo(5);

            RateLimitDecision refused = limiter.tryAcquire("k");
            assertThat(refused.allowed()).isFalse();
            assertThat(refused.retryAfter()).isEqualTo(Duration.ofSeconds(1));

            clock.advance(Duration.ofMillis(2500));          // 2.5 tokens
            assertThat(allowedOf(limiter, "k", 10)).isEqualTo(2);
            assertThat(limiter.tryAcquire("k").retryAfter()).isEqualTo(Duration.ofMillis(500));
        }

        @Test
        void neverRefillsBeyondCapacity() {
            var limiter = new TokenBucketRateLimiter(3, 10.0, clock, 100);
            allowedOf(limiter, "k", 3);
            clock.advance(Duration.ofHours(1));
            assertThat(allowedOf(limiter, "k", 10)).isEqualTo(3);
        }

        @Test
        void refusedRequestsDoNotConsumeTokens() {
            var limiter = new TokenBucketRateLimiter(1, 1.0, clock, 100);
            limiter.tryAcquire("k");
            for (int i = 0; i < 5; i++) {
                clock.advance(Duration.ofMillis(100));
                assertThat(limiter.tryAcquire("k").allowed()).isFalse();
            }
            clock.advance(Duration.ofMillis(500));            // 1.0 s since the token was taken
            assertThat(limiter.tryAcquire("k").allowed()).isTrue();
        }

        @Test
        void rejectsANonsensicalConfiguration() {
            assertThatThrownBy(() -> new TokenBucketRateLimiter(0, 1.0, clock, 100))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new TokenBucketRateLimiter(1, 0, clock, 100))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Nested
    class Common {

        private final List<Function<Integer, RateLimiter>> all = List.of(
                max -> new FixedWindowRateLimiter(10, MINUTE, clock, max),
                max -> new SlidingWindowRateLimiter(10, MINUTE, clock, max),
                max -> new TokenBucketRateLimiter(10, 0.001, clock, max));

        @Test
        void concurrentCallersNeverExceedTheLimit() throws Exception {
            for (Function<Integer, RateLimiter> factory : all) {
                RateLimiter limiter = factory.apply(100);
                ExecutorService pool = Executors.newFixedThreadPool(16);
                try {
                    CountDownLatch start = new CountDownLatch(1);
                    List<Future<Boolean>> results = new ArrayList<>();
                    for (int i = 0; i < 200; i++) {
                        results.add(pool.submit(() -> {
                            start.await();
                            return limiter.tryAcquire("hot").allowed();
                        }));
                    }
                    start.countDown();
                    long allowed = 0;
                    for (Future<Boolean> r : results) {
                        if (r.get()) {
                            allowed++;
                        }
                    }
                    assertThat(allowed).as(limiter.getClass().getSimpleName()).isEqualTo(10);
                } finally {
                    pool.shutdownNow();
                }
            }
        }

        @Test
        void aFullTableFailsOpenForNewKeysButStillLimitsKnownOnes() {
            for (Function<Integer, RateLimiter> factory : all) {
                RateLimiter limiter = factory.apply(2);
                allowedOf(limiter, "a", 10);
                allowedOf(limiter, "b", 10);
                String name = limiter.getClass().getSimpleName();
                assertThat(limiter.tryAcquire("a").allowed()).as(name).isFalse();
                assertThat(allowedOf(limiter, "c", 50)).as(name).isEqualTo(50);
            }
        }

        @Test
        void idleKeysAreEvictedToMakeRoom() {
            var limiter = new FixedWindowRateLimiter(1, MINUTE, clock, 2);
            limiter.tryAcquire("a");
            limiter.tryAcquire("b");
            clock.advance(MINUTE);                            // a and b are idle now
            assertThat(limiter.tryAcquire("c").allowed()).isTrue();
            assertThat(limiter.tryAcquire("c").allowed()).isFalse();   // c is tracked, not failed open
            assertThat(limiter.trackedKeys()).isEqualTo(1);
        }

        @Test
        void idleKeysAreSweptPeriodicallyEvenWhenTheTableIsNotFull() {
            var limiter = new TokenBucketRateLimiter(2, 1.0, clock, 100);
            for (int i = 0; i < 50; i++) {
                limiter.tryAcquire("k" + i);
            }
            assertThat(limiter.trackedKeys()).isEqualTo(50);
            clock.advance(Duration.ofSeconds(2));             // all buckets full again = idle
            limiter.tryAcquire("fresh");
            assertThat(limiter.trackedKeys()).isEqualTo(1);
        }

        @Test
        void aSweepRunsAtMostOncePerSecond() {
            var limiter = new TokenBucketRateLimiter(2, 10.0, clock, 100);
            limiter.tryAcquire("first");                      // sweep #1 here, next one due in 1 s
            for (int i = 0; i < 10; i++) {
                limiter.tryAcquire("k" + i);
            }
            clock.advance(Duration.ofMillis(500));            // all full again, but no sweep due
            limiter.tryAcquire("x");
            assertThat(limiter.trackedKeys()).isEqualTo(12);
        }

        @Test
        void aFullTableSweepsIdleKeysBeforeFailingOpen() {
            var limiter = new TokenBucketRateLimiter(1, 10.0, clock, 2);
            limiter.tryAcquire("a");                          // periodic sweep runs here; next in 1 s
            limiter.tryAcquire("b");
            clock.advance(Duration.ofMillis(200));            // a and b full again, no periodic sweep due
            assertThat(limiter.tryAcquire("c").allowed()).isTrue();
            assertThat(limiter.tryAcquire("c").allowed()).isFalse();   // tracked, so limited
        }

        @Test
        void aFixedWindowResetsEvenWhenNoSweepRemovedIt() {
            var limiter = new FixedWindowRateLimiter(1, MINUTE, clock, 100);
            limiter.tryAcquire("a");                          // sweep at t=0
            clock.advance(Duration.ofMillis(500));
            limiter.tryAcquire("b");                          // b's window: [0.5 s, 60.5 s)
            clock.advance(Duration.ofMillis(59_700));         // t=60.2: sweep runs, b not expired yet
            assertThat(limiter.tryAcquire("b").allowed()).isFalse();
            clock.advance(Duration.ofMillis(400));            // t=60.6: b expired, next sweep at 61.2
            assertThat(limiter.tryAcquire("b").allowed()).isTrue();
            assertThat(limiter.tryAcquire("b").allowed()).isFalse();
        }

        @Test
        void aBucketIsCappedEvenWhenNoSweepRemovedIt() {
            var limiter = new TokenBucketRateLimiter(3, 10.0, clock, 100);
            assertThat(allowedOf(limiter, "k", 3)).isEqualTo(3);   // sweep at t=0
            clock.advance(Duration.ofMillis(900));            // 9 tokens' worth of refill, capped at 3
            assertThat(allowedOf(limiter, "k", 10)).isEqualTo(3);
        }

        @Test
        void aRefusalAlwaysCarriesAPositiveRetryAfter() {
            assertThat(RateLimitDecision.refuse(Duration.ZERO).retryAfter()).isPositive();
            assertThat(RateLimitDecision.refuse(Duration.ofSeconds(-1)).retryAfter()).isPositive();
            assertThat(RateLimitDecision.allow(-3).remaining()).isZero();
        }
    }
}
