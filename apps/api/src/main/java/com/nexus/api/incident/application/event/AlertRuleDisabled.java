package com.nexus.api.incident.application.event;

import com.nexus.api.shared.application.event.IntegrationEvent;
import java.time.Instant;
import java.util.UUID;

/** An alert rule was disabled. Integration event (ADR-024/040): ids and enum names only (never domain types, R6). */
public record AlertRuleDisabled(UUID organizationId, UUID projectId, UUID alertRuleId, Instant occurredAt)
        implements IntegrationEvent {
}
