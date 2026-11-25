package com.nexus.api.incident.application.event;

import com.nexus.api.incident.domain.model.IncidentSeverity;
import com.nexus.api.incident.domain.model.IncidentSource;
import com.nexus.api.shared.application.event.IntegrationEvent;
import java.time.Instant;
import java.util.UUID;

/** An incident was opened, by a person or by an alert rule. Integration event (ADR-024/040): ids and enums only. */
public record IncidentOpened(UUID organizationId, UUID projectId, UUID incidentId, IncidentSeverity severity, IncidentSource source, Instant occurredAt)
        implements IntegrationEvent {
}
