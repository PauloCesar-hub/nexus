package com.nexus.api.incident.application.event;

import com.nexus.api.incident.domain.model.IncidentStatus;
import com.nexus.api.shared.application.event.IntegrationEvent;
import java.time.Instant;
import java.util.UUID;

/** An incident moved from -> to. Integration event (ADR-024/040): ids and enums only. */
public record IncidentStatusChanged(UUID organizationId, UUID projectId, UUID incidentId, IncidentStatus from, IncidentStatus to, Instant occurredAt)
        implements IntegrationEvent {
}
