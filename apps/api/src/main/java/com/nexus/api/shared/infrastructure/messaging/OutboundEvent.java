package com.nexus.api.shared.infrastructure.messaging;

import java.time.Instant;
import java.util.UUID;

/** An outbox row on its way to the broker (ADR-027). {@code eventId} becomes the AMQP message-id. */
public record OutboundEvent(UUID eventId, String type, String routingKey, String payloadJson, UUID tenantId,
                            UUID actorId, Instant occurredAt) {
}
