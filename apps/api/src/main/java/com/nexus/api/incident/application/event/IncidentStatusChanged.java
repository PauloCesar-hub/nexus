package com.nexus.api.incident.application.event;

import com.nexus.api.shared.application.event.IntegrationEvent;
import java.time.Instant;
import java.util.UUID;

/** An incident moved from -> to. Integration event (ADR-024/040): ids and enum names only (never domain types, R6). */
public record IncidentStatusChanged(UUID organizationId, UUID projectId, UUID incidentId, String from, String to, Instant occurredAt)
        implements IntegrationEvent {
}
