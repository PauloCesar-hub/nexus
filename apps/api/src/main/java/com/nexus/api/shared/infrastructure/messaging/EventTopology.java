package com.nexus.api.shared.infrastructure.messaging;

/** Names of the broker topology (ADR-027). */
public final class EventTopology {

    /** Topic exchange every integration event is published to, routing key {@code <context>.<EventType>}. */
    public static final String EXCHANGE = "nexus.events";

    public static final String HEADER_TENANT = "x-nexus-tenant-id";
    public static final String HEADER_ACTOR = "x-nexus-actor-id";
    public static final String HEADER_ATTEMPT = "x-nexus-attempt";
    public static final String HEADER_FAILURE = "x-nexus-failure";

    private EventTopology() {
    }

    /**
     * The single fixed-delay retry queue of releases before ADR-066. It is still declared, so a
     * previous release running during a rolling update can forward to it (expand/contract). It is
     * removed once no release uses it.
     */
    public static String retryQueue(String queue) {
        return queue + ".retry";
    }

    /** One retry queue per delay (ADR-066): {@code <queue>.retry.<ms>ms}. The name carries its TTL. */
    public static String retryQueue(String queue, java.time.Duration delay) {
        return queue + ".retry." + delay.toMillis() + "ms";
    }

    public static String deadLetterQueue(String queue) {
        return queue + ".dlq";
    }
}
