package com.nexus.api.automation.application.event;

import com.nexus.api.shared.application.event.IntegrationEvent;
import java.time.Instant;
import java.util.UUID;

/** An automation fired for an event: DONE or SKIPPED (with a reason code). Integration event (ADR-024/042): ids and enum names only. */
public record AutomationRan(UUID organizationId, UUID projectId, UUID automationId, UUID eventId, String outcome, String reason, UUID incidentId, Instant occurredAt)
        implements IntegrationEvent {
}
