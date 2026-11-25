package com.nexus.api.incident.application.event;

import com.nexus.api.incident.domain.model.IncidentSeverity;
import com.nexus.api.shared.application.event.IntegrationEvent;
import java.time.Instant;
import java.util.UUID;

/** An alert rule was created. Integration event (ADR-024/040): ids and enums only. */
public record AlertRuleCreated(UUID organizationId, UUID projectId, UUID alertRuleId, IncidentSeverity severity, Instant occurredAt)
        implements IntegrationEvent {
}
