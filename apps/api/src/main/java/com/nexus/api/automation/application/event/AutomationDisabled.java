package com.nexus.api.automation.application.event;

import com.nexus.api.shared.application.event.IntegrationEvent;
import java.time.Instant;
import java.util.UUID;

/** An automation was disabled. Integration event (ADR-024/042): ids and enum names only. */
public record AutomationDisabled(UUID organizationId, UUID projectId, UUID automationId, Instant occurredAt)
        implements IntegrationEvent {
}
