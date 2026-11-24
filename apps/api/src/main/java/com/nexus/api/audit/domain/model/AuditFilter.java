package com.nexus.api.audit.domain.model;

import java.util.UUID;

/** One tenant's trail, optionally narrowed (every non-null field must match). */
public record AuditFilter(UUID tenantId, AuditEventType type, UUID actorId, UUID resourceId) {

    public AuditFilter {
        if (tenantId == null) {
            throw new IllegalArgumentException("tenantId is required: the trail is always read per tenant");
        }
    }
}
