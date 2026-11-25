package com.nexus.api.shared.infrastructure.ratelimit;

import com.nexus.api.shared.application.ratelimit.RateLimiter;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;

/**
 * ROADMAP 7.2: what one distributed decision costs. Opt-in, never in CI:
 * {@code ./mvnw test -Dtest=RedisRateLimiterBenchmark -Dnexus.benchmark=true}.
 * Redis runs in Docker: on macOS that adds the VM's network hop, so these are
 * upper bounds for a same-host deployment. Results: docs/learning/rate-limiting.md.
 */
@EnabledIfSystemProperty(named = "nexus.benchmark", matches = "true")
class RedisRateLimiterBenchmark {

    @Test
    @SuppressWarnings("resource")
    void latencyAndThroughput() throws Exception {
        var redis = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);
        redis.start();
        var connections = new LettuceConnectionFactory(
                new RedisStandaloneConfiguration(redis.getHost(), redis.getMappedPort(6379)),
                LettuceClientConfiguration.builder().commandTimeout(Duration.ofSeconds(2)).build());
        connections.afterPropertiesSet();
        connections.start();
        try {
            StringRedisTemplate template = new StringRedisTemplate(connections);
            RateLimiter bucket = RedisRateLimiter.tokenBucket(template, "bench-tb", 1_000_000, 1_000_000);
            RateLimiter window = RedisRateLimiter.slidingWindow(template, "bench-sw", 1_000_000, Duration.ofMinutes(1));
            for (RateLimiter limiter : List.of(bucket, window)) {
                for (int i = 0; i < 5_000; i++) {
                    limiter.tryAcquire("warm-" + (i % 100));
                }
            }
            report("token bucket", bucket);
            report("sliding window", window);
        } finally {
            connections.destroy();
            redis.stop();
        }
    }

    private static void report(String name, RateLimiter limiter) throws Exception {
        int n = 20_000;
        long[] nanos = new long[n];
        for (int i = 0; i < n; i++) {
            long t0 = System.nanoTime();
            limiter.tryAcquire("user-" + (i % 1_000));
            nanos[i] = System.nanoTime() - t0;
        }
        Arrays.sort(nanos);

        int threads = 16;
        int perThread = 5_000;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        long t0 = System.nanoTime();
        List<Future<?>> done = new ArrayList<>();
        for (int t = 0; t < threads; t++) {
            int offset = t;
            done.add(pool.submit(() -> {
                for (int i = 0; i < perThread; i++) {
                    limiter.tryAcquire("user-" + ((i + offset) % 1_000));
                }
            }));
        }
        for (Future<?> f : done) {
            f.get();
        }
        double seconds = (System.nanoTime() - t0) / 1e9;
        pool.shutdown();
        System.out.printf("%-15s p50 %4d us | p99 %5d us | %d threads: %,.0f decisions/s%n", name,
                nanos[n / 2] / 1000, nanos[(int) (n * 0.99)] / 1000, threads, threads * perThread / seconds);
    }
}
