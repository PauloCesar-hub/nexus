package com.nexus.api.shared.infrastructure.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nexus.api.shared.application.ratelimit.RateLimitDecision;
import com.nexus.api.shared.application.ratelimit.RateLimiter;
import com.nexus.api.shared.application.ratelimit.RateLimiterFactory;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;

/** ROADMAP 7.2 / ADR-036: the Lua scripts against a real Redis. */
@Tag("integration")
class RedisRateLimiterIntegrationTest {

    @SuppressWarnings("resource")
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    private static final List<LettuceConnectionFactory> CONNECTIONS = new ArrayList<>();
    private static final List<RateLimitRedis> OWN = new ArrayList<>();
    private static StringRedisTemplate instanceA;
    private static StringRedisTemplate instanceB;

    @BeforeAll
    static void start() {
        REDIS.start();
        instanceA = template(REDIS.getHost(), REDIS.getMappedPort(6379));
        instanceB = template(REDIS.getHost(), REDIS.getMappedPort(6379));   // a second process' connection
    }

    @AfterAll
    static void stop() {
        CONNECTIONS.forEach(LettuceConnectionFactory::destroy);
        OWN.forEach(RateLimitRedis::destroy);
        REDIS.stop();
    }

    private static StringRedisTemplate template(String host, int port) {
        var connections = new LettuceConnectionFactory(new RedisStandaloneConfiguration(host, port),
                LettuceClientConfiguration.builder().commandTimeout(Duration.ofMillis(500)).build());
        connections.afterPropertiesSet();
        connections.start();
        CONNECTIONS.add(connections);
        return new StringRedisTemplate(connections);
    }

    private static String name() {
        return "t" + UUID.randomUUID().toString().substring(0, 8);
    }

    @Test
    void tokenBucketAllowsTheBurstThenRefusesWithARetryAfter() {
        RateLimiter limiter = RedisRateLimiter.tokenBucket(instanceA, name(), 5, 1.0);
        for (int i = 4; i >= 0; i--) {
            RateLimitDecision d = limiter.tryAcquire("k");
            assertThat(d.allowed()).isTrue();
            assertThat(d.remaining()).isEqualTo(i);
        }
        RateLimitDecision refused = limiter.tryAcquire("k");
        assertThat(refused.allowed()).isFalse();
        assertThat(refused.retryAfter()).isPositive().isLessThanOrEqualTo(Duration.ofSeconds(1));
        assertThat(limiter.tryAcquire("other").allowed()).isTrue();
    }

    /**
     * Redis' clock cannot be mocked: a short real wait. It must stay well
     * inside the key's TTL - an EXPIRED key comes back as a full bucket, which
     * would pass this test even with no refill logic at all (a mutant did).
     * The cap itself is not observable: the key expires exactly when the
     * bucket would reach capacity (ADR-036).
     *
     * <p>Every phase has a wide margin under load: draining 5 tokens takes a few
     * ms (~0.01 tokens' worth at 2/s - a first version drained 100 at 10/s,
     * and under a full-suite load those 100 round trips took > 100 ms, refilling a
     * token before the "empty" assertion); 1.6 s refills ~3.2; the key lives 2.5 s.
     */
    @Test
    void tokenBucketRefillsPartiallyWhileTheKeyLives() throws InterruptedException {
        RateLimiter limiter = RedisRateLimiter.tokenBucket(instanceA, name(), 5, 2.0);   // 1 token / 500 ms
        for (int i = 0; i < 5; i++) {
            assertThat(limiter.tryAcquire("k").allowed()).isTrue();
        }
        assertThat(limiter.tryAcquire("k").allowed()).isFalse();   // empty; key lives 2.5 s
        Thread.sleep(1_600);                                       // ~3.2 tokens
        long allowed = 0;
        for (int i = 0; i < 10; i++) {
            allowed += limiter.tryAcquire("k").allowed() ? 1 : 0;
        }
        assertThat(allowed).isBetween(2L, 4L);
    }

    @Test
    void slidingWindowAllowsTheLimitThenRefuses() {
        RateLimiter limiter = RedisRateLimiter.slidingWindow(instanceA, name(), 5, Duration.ofMinutes(10));
        for (int i = 0; i < 5; i++) {
            assertThat(limiter.tryAcquire("k").allowed()).isTrue();
        }
        RateLimitDecision refused = limiter.tryAcquire("k");
        assertThat(refused.allowed()).isFalse();
        assertThat(refused.retryAfter()).isPositive().isLessThanOrEqualTo(Duration.ofMinutes(10));
    }

    @Test
    void twoInstancesShareOneBudgetAndNeverExceedIt() throws Exception {
        String name = name();
        RateLimiter onA = RedisRateLimiter.tokenBucket(instanceA, name, 50, 0.001);
        RateLimiter onB = RedisRateLimiter.tokenBucket(instanceB, name, 50, 0.001);
        ExecutorService pool = Executors.newFixedThreadPool(16);
        try {
            CountDownLatch go = new CountDownLatch(1);
            List<Future<Boolean>> results = new ArrayList<>();
            for (int i = 0; i < 400; i++) {
                RateLimiter limiter = i % 2 == 0 ? onA : onB;
                results.add(pool.submit(() -> {
                    go.await();
                    return limiter.tryAcquire("hot").allowed();
                }));
            }
            go.countDown();
            long allowed = 0;
            for (Future<Boolean> r : results) {
                allowed += r.get() ? 1 : 0;
            }
            assertThat(allowed).isEqualTo(50);   // not 100: one budget, not one per instance
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void keysExpireOnceTheyAreIndistinguishableFromAFreshKey() {
        String bucket = name();
        RedisRateLimiter.tokenBucket(instanceA, bucket, 10, 0.1).tryAcquire("k");
        // One token short at 0.1/s: allow time for a separate PTTL round trip under load.
        assertThat(instanceA.getExpire("nexus:rl:" + bucket + ":k", java.util.concurrent.TimeUnit.MILLISECONDS))
                .isBetween(1L, 10_000L);

        String window = name();
        RedisRateLimiter.slidingWindow(instanceA, window, 10, Duration.ofSeconds(30)).tryAcquire("k");
        assertThat(instanceA.getExpire("nexus:rl:" + window + ":k", java.util.concurrent.TimeUnit.MILLISECONDS))
                .isBetween(59_000L, 60_000L);   // two windows: after that, no state = no change
    }

    private static RateLimiterFactory factory(String host, int port, SimpleMeterRegistry meters) {
        var shared = new LettuceConnectionFactory(new RedisStandaloneConfiguration(host, port));
        var own = new RateLimitRedis(shared, Duration.ofMillis(250));
        OWN.add(own);
        return new RateLimiterFactories().rateLimiterFactory("redis",
                new StaticListableBeanFactory(Map.of("rateLimitRedis", own)).getBeanProvider(RateLimitRedis.class),
                meters);
    }

    @Test
    void theLimitersHaveTheirOwnShortTimeoutConnection() {
        var own = new RateLimitRedis(new LettuceConnectionFactory(new RedisStandaloneConfiguration(
                REDIS.getHost(), REDIS.getMappedPort(6379))), Duration.ofMillis(250));
        OWN.add(own);
        assertThat(own.commandTimeout()).isEqualTo(Duration.ofMillis(250));
        assertThat(RedisRateLimiter.tokenBucket(own.template(), name(), 5, 1.0).tryAcquire("k").allowed()).isTrue();
    }

    @Test
    void aHungStoreCostsAtMostTheShortTimeoutThenFallsBack() throws Exception {
        // Chaos F1 (ADR-066): TCP open, no answer. With the shared 2 s timeout this froze every request.
        var meters = new SimpleMeterRegistry();
        RateLimiter limiter = factory(REDIS.getHost(), REDIS.getMappedPort(6379), meters).tokenBucket(name(), 100, 1.0);
        assertThat(limiter.tryAcquire("k").allowed()).as("connected first").isTrue();
        REDIS.getDockerClient().pauseContainerCmd(REDIS.getContainerId()).exec();
        try {
            long started = System.nanoTime();
            assertThat(limiter.tryAcquire("k").allowed()).isTrue();
            Duration first = Duration.ofNanos(System.nanoTime() - started);
            started = System.nanoTime();
            assertThat(limiter.tryAcquire("k").allowed()).isTrue();
            Duration second = Duration.ofNanos(System.nanoTime() - started);
            assertThat(first).as("the call that opens the breaker").isLessThan(Duration.ofMillis(1_000));
            assertThat(second).as("breaker open: Redis not asked").isLessThan(Duration.ofMillis(50));
        } finally {
            REDIS.getDockerClient().unpauseContainerCmd(REDIS.getContainerId()).exec();
        }
    }

    @Test
    void anUnreachableStoreFallsBackToPerInstanceLimitsQuickly() {
        var meters = new SimpleMeterRegistry();
        RateLimiterFactory factory = factory("localhost", 1, meters);
        RateLimiter limiter = factory.tokenBucket("user", 2, 0.001);

        long started = System.nanoTime();
        assertThat(limiter.tryAcquire("k").allowed()).isTrue();
        assertThat(limiter.tryAcquire("k").allowed()).isTrue();
        assertThat(limiter.tryAcquire("k").allowed()).as("still limited, not open").isFalse();
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(3));
        assertThat(meters.counter("nexus.ratelimit.fallback", "limiter", "user").count()).isEqualTo(3);
        assertThat(meters.counter("nexus.ratelimit.decisions", "limiter", "user", "outcome", "refused").count())
                .isEqualTo(1);
    }

    @Test
    void anUnknownStoreIsAStartupError() {
        assertThatThrownBy(() -> new RateLimiterFactories().rateLimiterFactory("memcached",
                new StaticListableBeanFactory().getBeanProvider(RateLimitRedis.class), new SimpleMeterRegistry()))
                .isInstanceOf(IllegalStateException.class);
    }
}
