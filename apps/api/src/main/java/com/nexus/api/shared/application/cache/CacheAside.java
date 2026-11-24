package com.nexus.api.shared.application.cache;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * In-process cache-aside (ROADMAP 6.3, ADR-033). Deliberately not bare
 * {@code @Cacheable}:
 * <ul>
 *   <li><b>TTL with jitter</b> (+-10%) so entries loaded together do not all
 *       expire together.</li>
 *   <li><b>Stampede protection</b>: concurrent misses on one key share ONE
 *       load (single flight); the others wait for its result.</li>
 *   <li><b>Negative caching</b>: "absent" is cached too, with a shorter TTL,
 *       so made-up ids cannot hammer the database.</li>
 *   <li><b>Invalidation on write</b>, now AND after commit; a per-key
 *       generation stops a load that started before an invalidation from
 *       writing its stale value back afterwards (the classic cache-aside race).</li>
 *   <li><b>Metrics</b>: {@code nexus.cache.requests{cache,result=hit|miss}},
 *       {@code nexus.cache.loads}, {@code nexus.cache.invalidations}.</li>
 * </ul>
 * Bounded: past {@code maxEntries} expired entries are swept and, if still
 * full, new values are simply not cached (correctness never depends on it).
 */
public final class CacheAside<K, V> {

    private record Entry<V>(Optional<V> value, Instant expiresAt) {
    }

    private final String name;
    private final Duration ttl;
    private final Duration negativeTtl;
    private final int maxEntries;
    private final boolean enabled;
    private final Clock clock;
    private final CacheInvalidationBus bus;
    private final Map<K, Entry<V>> entries = new ConcurrentHashMap<>();
    private final Map<K, CompletableFuture<Optional<V>>> inFlight = new ConcurrentHashMap<>();
    private final Map<K, AtomicLong> generations = new ConcurrentHashMap<>();
    private final Counter hits;
    private final Counter misses;
    private final Counter loads;
    private final Counter invalidations;

    public CacheAside(String name, Duration ttl, Duration negativeTtl, int maxEntries, boolean enabled,
                      MeterRegistry meters, CacheInvalidationBus bus, Clock clock) {
        this.name = name;
        this.ttl = ttl;
        this.negativeTtl = negativeTtl;
        this.maxEntries = maxEntries;
        this.enabled = enabled;
        this.clock = clock;
        this.bus = bus;
        this.hits = Counter.builder("nexus.cache.requests").tag("cache", name).tag("result", "hit").register(meters);
        this.misses = Counter.builder("nexus.cache.requests").tag("cache", name).tag("result", "miss").register(meters);
        this.loads = Counter.builder("nexus.cache.loads").tag("cache", name).register(meters);
        this.invalidations = Counter.builder("nexus.cache.invalidations").tag("cache", name).register(meters);
        meters.gauge("nexus.cache.size", java.util.List.of(io.micrometer.core.instrument.Tag.of("cache", name)),
                entries, Map::size);
    }

    public String name() {
        return name;
    }

    public Optional<V> get(K key, Function<K, Optional<V>> loader) {
        if (!enabled) {
            return loader.apply(key);
        }
        Entry<V> cached = entries.get(key);
        if (cached != null && clock.instant().isBefore(cached.expiresAt())) {
            hits.increment();
            return cached.value();
        }
        misses.increment();
        CompletableFuture<Optional<V>> mine = new CompletableFuture<>();
        CompletableFuture<Optional<V>> running = inFlight.putIfAbsent(key, mine);
        if (running != null) {
            return running.join();   // someone is already loading this key: share the result
        }
        long generation = generation(key).get();
        try {
            loads.increment();
            Optional<V> loaded = loader.apply(key);
            store(key, loaded, generation);
            mine.complete(loaded);
            return loaded;
        } catch (RuntimeException failure) {
            mine.completeExceptionally(failure);
            throw failure;
        } finally {
            inFlight.remove(key, mine);
        }
    }

    /** Drop the key here now, again after the current transaction commits, and on the other instances. */
    public void invalidateOnWrite(K key) {
        evictLocally(key);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    evictLocally(key);
                    bus.broadcast(name, key.toString());
                }
            });
        } else {
            bus.broadcast(name, key.toString());
        }
    }

    /** Local eviction only (what an invalidation from ANOTHER instance does here). */
    public void evictLocally(K key) {
        generation(key).incrementAndGet();
        entries.remove(key);
        invalidations.increment();
    }

    public int size() {
        return entries.size();
    }

    private void store(K key, Optional<V> value, long generationAtLoad) {
        if (generation(key).get() != generationAtLoad) {
            return;   // invalidated while we were loading: our value may be stale - don't cache it
        }
        if (entries.size() >= maxEntries) {
            Instant now = clock.instant();
            entries.entrySet().removeIf(e -> !now.isBefore(e.getValue().expiresAt()));
            if (entries.size() >= maxEntries) {
                return;
            }
        }
        Duration base = value.isPresent() ? ttl : negativeTtl;
        long jitter = (long) (base.toMillis() * 0.1 * (ThreadLocalRandom.current().nextDouble() * 2 - 1));
        entries.put(key, new Entry<>(value, clock.instant().plus(base).plusMillis(jitter)));
    }

    private AtomicLong generation(K key) {
        return generations.computeIfAbsent(key, k -> new AtomicLong());
    }
}
