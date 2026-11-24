package com.nexus.api.realtime.infrastructure.messaging;

import java.util.Map;
import java.util.UUID;

/**
 * What travels between instances on the Redis channel (ADR-032): which local
 * destination to deliver to, and the ids-only payload.
 *
 * @param kind     {@code PROJECT} -> /topic/projects/{target}; {@code USER} -> that user's notification queue
 * @param target   the project id or the user id
 */
public record RealtimeEnvelope(String kind, UUID target, Map<String, Object> payload) {

    public static final String PROJECT = "PROJECT";
    public static final String USER = "USER";
}
