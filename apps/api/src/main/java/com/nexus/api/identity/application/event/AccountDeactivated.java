package com.nexus.api.identity.application.event;

import java.time.Instant;
import java.util.UUID;

/** The user deactivated their own account. Integration event (ADR-024). */
public record AccountDeactivated(UUID userId, Instant occurredAt) {
}
