package com.nexus.api.audit.application.query;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** Read model of one audit record. */
public record AuditEntry(UUID id, String type, UUID actorId, UUID resourceId, Map<String, Object> metadata,
                         Instant occurredAt) {
}
