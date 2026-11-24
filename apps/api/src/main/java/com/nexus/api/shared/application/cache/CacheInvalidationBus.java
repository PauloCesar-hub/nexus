package com.nexus.api.shared.application.cache;

/**
 * Tells OTHER instances to drop a key (ADR-033). Without it, another instance
 * serves its copy until the TTL ends. The local implementation is a no-op.
 */
public interface CacheInvalidationBus {

    void broadcast(String cache, String key);
}
