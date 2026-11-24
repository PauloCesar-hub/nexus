package com.nexus.api.issue.application.event;

import java.time.Instant;
import java.util.UUID;

/** A project label was created. Integration event (ADR-024). */
public record LabelCreated(UUID projectId, UUID labelId, Instant occurredAt) {
}
