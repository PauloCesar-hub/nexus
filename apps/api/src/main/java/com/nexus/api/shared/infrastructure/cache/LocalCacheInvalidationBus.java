package com.nexus.api.shared.infrastructure.cache;

import com.nexus.api.shared.application.cache.CacheInvalidationBus;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** One process: nobody else to tell (ADR-033). */
@Component
@ConditionalOnProperty(name = "nexus.cache.invalidation", havingValue = "local", matchIfMissing = true)
public class LocalCacheInvalidationBus implements CacheInvalidationBus {

    @Override
    public void broadcast(String cache, String key) {
        // no other instances
    }
}
