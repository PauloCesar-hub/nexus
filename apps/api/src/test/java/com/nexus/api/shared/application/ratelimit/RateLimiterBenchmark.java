package com.nexus.api.shared.application.ratelimit;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/**
 * ROADMAP 7.1: rough comparison, NOT run in CI (noisy shared runners). Run with
 * {@code ./mvnw test -Dtest=RateLimiterBenchmark -Dnexus.benchmark=true}.
 * A hand-rolled loop, not JMH: good enough to compare the three against each
 * other on one machine, not to quote absolute numbers. Results: docs/learning/rate-limiting.md.
 */
@EnabledIfSystemProperty(named = "nexus.benchmark", matches = "true")
class RateLimiterBenchmark {

    private static final int THREADS = 8;
    private static final int OPS_PER_THREAD = 2_000_000;
    private static final int KEYS = 100_000;

    private static Map<String, Supplier<RateLimiter>> limiters() {
        Clock clock = Clock.systemUTC();
        Map<String, Supplier<RateLimiter>> m = new LinkedHashMap<>();
        m.put("fixed window", () -> new FixedWindowRateLimiter(1_000, Duration.ofMinutes(1), clock, 1_000_000));
        m.put("sliding window", () -> new SlidingWindowRateLimiter(1_000, Duration.ofMinutes(1), clock, 1_000_000));
        m.put("token bucket", () -> new TokenBucketRateLimiter(1_000, 16.7, clock, 1_000_000));
        return m;
    }

    @Test
    void compare() throws Exception {
        for (int round = 0; round < 2; round++) {   // round 0 = JIT warm-up, not printed
            for (var e : limiters().entrySet()) {
                double hot = throughput(e.getValue().get(), true);
                double spread = throughput(e.getValue().get(), false);
                long bytes = bytesPerKey(e.getValue());
                if (round == 1) {
                    System.out.printf("%-15s hot key: %6.1f Mops/s | %d keys: %6.1f Mops/s | ~%d B/key%n",
                            e.getKey(), hot / 1e6, KEYS, spread / 1e6, bytes);
                }
            }
        }
    }

    private static double throughput(RateLimiter limiter, boolean hotKey) throws Exception {
        String[] keys = new String[KEYS];
        for (int i = 0; i < KEYS; i++) {
            keys[i] = "user-" + i;
        }
        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<?>> done = new ArrayList<>();
            for (int t = 0; t < THREADS; t++) {
                done.add(pool.submit(() -> {
                    start.await();
                    ThreadLocalRandom r = ThreadLocalRandom.current();
                    long sink = 0;
                    for (int i = 0; i < OPS_PER_THREAD; i++) {
                        sink += limiter.tryAcquire(hotKey ? "hot" : keys[r.nextInt(KEYS)]).remaining();
                    }
                    return sink;
                }));
            }
            long t0 = System.nanoTime();
            start.countDown();
            for (Future<?> f : done) {
                f.get();
            }
            return (double) THREADS * OPS_PER_THREAD / ((System.nanoTime() - t0) / 1e9);
        } finally {
            pool.shutdownNow();
        }
    }

    private static long bytesPerKey(Supplier<RateLimiter> factory) {
        Runtime rt = Runtime.getRuntime();
        System.gc();
        long before = rt.totalMemory() - rt.freeMemory();
        RateLimiter limiter = factory.get();
        for (int i = 0; i < KEYS; i++) {
            limiter.tryAcquire("user-" + i);
        }
        System.gc();
        long after = rt.totalMemory() - rt.freeMemory();
        limiter.tryAcquire("keep-alive");   // keep it reachable past the measurement
        return (after - before) / KEYS;
    }
}
