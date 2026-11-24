package com.nexus.api.shared.application.cache;

import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Creates and names every {@link CacheAside} (ADR-033), so an invalidation
 * arriving from another instance - only a cache name and a key string - can be
 * applied here. {@code nexus.cache.enabled=false} turns every cache into a
 * pass-through (used to measure the difference).
 */
@Component
public class Caches {

    private record Registered(CacheAside<Object, ?> cache, Function<String, Object> keyParser) {
    }

    private final Map<String, Registered> byName = new ConcurrentHashMap<>();
    private final MeterRegistry meters;
    private final CacheInvalidationBus bus;
    private final boolean enabled;

    public Caches(MeterRegistry meters, CacheInvalidationBus bus, @Value("${nexus.cache.enabled:true}") boolean enabled) {
        this.meters = meters;
        this.bus = bus;
        this.enabled = enabled;
    }

    @SuppressWarnings("unchecked")
    public <K, V> CacheAside<K, V> create(String name, Duration ttl, Duration negativeTtl, int maxEntries,
                                          Function<String, K> keyParser) {
        CacheAside<K, V> cache = new CacheAside<>(name, ttl, negativeTtl, maxEntries, enabled, meters, bus,
                Clock.systemUTC());
        if (byName.putIfAbsent(name, new Registered((CacheAside<Object, ?>) (CacheAside<?, ?>) cache,
                (Function<String, Object>) keyParser)) != null) {
            throw new IllegalStateException("cache '" + name + "' declared twice");
        }
        return cache;
    }

    /** An invalidation broadcast by another instance. Unknown caches/keys are ignored. */
    public void evictFromRemote(String cacheName, String key) {
        Registered registered = byName.get(cacheName);
        if (registered != null) {
            registered.cache().evictLocally(registered.keyParser().apply(key));
        }
    }
}
