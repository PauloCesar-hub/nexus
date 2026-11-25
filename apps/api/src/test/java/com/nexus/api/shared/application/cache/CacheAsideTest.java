package com.nexus.api.shared.application.cache;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** ADR-033: the cache-aside guarantees, one by one. */
class CacheAsideTest {

    /** A clock the test moves by hand. */
    static final class TestClock extends Clock {
        Instant now = Instant.parse("2026-11-24T12:00:00Z");

        @Override
        public java.time.ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    private final TestClock clock = new TestClock();
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final List<String> broadcasts = new ArrayList<>();

    private CacheAside<String, String> cache(boolean enabled) {
        return new CacheAside<>("t", Duration.ofSeconds(30), Duration.ofSeconds(5), 100, enabled, meters,
                (c, k) -> broadcasts.add(c + ":" + k), clock);
    }

    @Test
    void aHitServesTheCachedValueAndCountsIt() {
        CacheAside<String, String> cache = cache(true);
        AtomicInteger loads = new AtomicInteger();
        for (int i = 0; i < 3; i++) {
            assertThat(cache.get("k", k -> Optional.of("v" + loads.incrementAndGet()))).contains("v1");
        }
        assertThat(loads).hasValue(1);
        assertThat(meters.counter("nexus.cache.requests", "cache", "t", "result", "hit").count()).isEqualTo(2);
        assertThat(meters.counter("nexus.cache.requests", "cache", "t", "result", "miss").count()).isEqualTo(1);
    }

    @Test
    void entriesExpireAfterTheTtlWithJitter() {
        CacheAside<String, String> cache = cache(true);
        AtomicInteger loads = new AtomicInteger();
        cache.get("k", k -> Optional.of("v" + loads.incrementAndGet()));
        clock.now = clock.now.plusSeconds(26);   // inside 30 s - 10 % jitter
        assertThat(cache.get("k", k -> Optional.of("v" + loads.incrementAndGet()))).contains("v1");
        clock.now = clock.now.plusSeconds(8);    // past 30 s + 10 % jitter
        assertThat(cache.get("k", k -> Optional.of("v" + loads.incrementAndGet()))).contains("v2");
    }

    @Test
    void absenceIsCachedForTheShorterNegativeTtl() {
        CacheAside<String, String> cache = cache(true);
        AtomicInteger loads = new AtomicInteger();
        for (int i = 0; i < 3; i++) {
            assertThat(cache.get("missing", k -> {
                loads.incrementAndGet();
                return Optional.empty();
            })).isEmpty();
        }
        assertThat(loads).as("made-up keys hit the loader once").hasValue(1);
        clock.now = clock.now.plusSeconds(6);   // negative TTL is 5 s (+-10 %)
        cache.get("missing", k -> {
            loads.incrementAndGet();
            return Optional.empty();
        });
        assertThat(loads).hasValue(2);
    }

    @Test
    void concurrentMissesShareOneLoad() throws Exception {
        CacheAside<String, String> cache = cache(true);
        AtomicInteger loads = new AtomicInteger();
        CountDownLatch release = new CountDownLatch(1);
        int threads = 20;
        CyclicBarrier startLine = new CyclicBarrier(threads);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<Optional<String>>> results = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                results.add(pool.submit(() -> {
                    startLine.await(5, TimeUnit.SECONDS);
                    return cache.get("hot", k -> {
                        loads.incrementAndGet();
                        try {
                            release.await(5, TimeUnit.SECONDS);   // a slow database
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                        return Optional.of("v");
                    });
                }));
            }
            Thread.sleep(200);
            release.countDown();
            for (Future<Optional<String>> r : results) {
                assertThat(r.get(10, TimeUnit.SECONDS)).contains("v");
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(loads).as("stampede protection: one database hit for 20 concurrent misses").hasValue(1);
    }

    @Test
    void aLoadThatRacedAnInvalidationDoesNotWriteItsStaleValueBack() {
        CacheAside<String, String> cache = cache(true);
        Optional<String> raced = cache.get("k", k -> {
            cache.evictLocally("k");   // a write commits WHILE we were reading the old value
            return Optional.of("stale");
        });
        assertThat(raced).contains("stale");   // the caller still gets what it read...
        assertThat(cache.get("k", k -> Optional.of("fresh"))).as("...but it was not cached").contains("fresh");
    }

    @Test
    void aReadAfterInvalidationStartsAFreshLoad() throws Exception {
        CacheAside<String, String> cache = cache(true);
        CountDownLatch reading = new CountDownLatch(1);
        var oldLoaderCanFinish = new java.util.concurrent.CompletableFuture<Void>();
        var oldRead = new java.util.concurrent.CompletableFuture<Optional<String>>();
        Thread.startVirtualThread(() -> oldRead.complete(cache.get("k", key -> {
            reading.countDown();
            oldLoaderCanFinish.join();
            return Optional.of("old");
        })));
        try {
            assertThat(reading.await(5, TimeUnit.SECONDS)).isTrue();
            cache.evictLocally("k");
            try (ExecutorService readers = Executors.newSingleThreadExecutor()) {
                var fresh = readers.submit(() -> cache.get("k", key -> Optional.of("new")));
                try {
                    assertThat(fresh.get(5, TimeUnit.SECONDS)).contains("new");
                } finally {
                    oldLoaderCanFinish.complete(null);
                }
            }
        } finally {
            oldLoaderCanFinish.complete(null);
        }
        assertThat(oldRead.get(5, TimeUnit.SECONDS)).contains("old");
        assertThat(cache.get("k", key -> Optional.empty())).contains("new");
    }

    @Test
    void writesInvalidateNowAndAgainAfterCommitThenTellOtherInstances() {
        CacheAside<String, String> cache = cache(true);
        cache.get("k", k -> Optional.of("old"));
        TransactionSynchronizationManager.initSynchronization();
        try {
            cache.invalidateOnWrite("k");
            assertThat(cache.size()).as("evicted immediately").isZero();
            cache.get("k", k -> Optional.of("old-again"));   // a concurrent reader before our commit
            assertThat(broadcasts).as("nothing broadcast before commit").isEmpty();
            for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
                sync.afterCommit();
            }
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
        assertThat(cache.get("k", k -> Optional.of("new"))).as("evicted again after commit").contains("new");
        assertThat(broadcasts).containsExactly("t:k");
    }

    @Test
    void disabledIsAPassThrough() {
        CacheAside<String, String> cache = cache(false);
        AtomicInteger loads = new AtomicInteger();
        cache.get("k", k -> Optional.of("v" + loads.incrementAndGet()));
        cache.get("k", k -> Optional.of("v" + loads.incrementAndGet()));
        assertThat(loads).hasValue(2);
    }
}
