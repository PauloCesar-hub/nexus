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

    public static String retryQueue(String queue) {
        return queue + ".retry";
    }

    public static String deadLetterQueue(String queue) {
        return queue + ".dlq";
    }
}
