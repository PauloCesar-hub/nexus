package com.nexus.api.automation.domain.model;

import java.time.Instant;
import java.util.UUID;

/** One firing of an automation for one event. {@code incidentId}: what OPEN_INCIDENT opened, or the note's incident. */
public record AutomationRun(UUID id, UUID automationId, UUID eventId, RunOutcome outcome, String reason,
                            UUID incidentId, Instant occurredAt) {
}
