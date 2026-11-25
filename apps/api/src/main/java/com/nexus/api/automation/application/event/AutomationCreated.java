package com.nexus.api.automation.application.event;

import com.nexus.api.shared.application.event.IntegrationEvent;
import java.time.Instant;
import java.util.UUID;

/** An automation was created. Integration event (ADR-024/042): ids and enum names only. */
public record AutomationCreated(UUID organizationId, UUID projectId, UUID automationId, String trigger, String action, Instant occurredAt)
        implements IntegrationEvent {
}
