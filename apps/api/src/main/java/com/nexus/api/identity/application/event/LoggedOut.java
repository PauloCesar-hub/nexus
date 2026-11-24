package com.nexus.api.identity.application.event;

import java.time.Instant;
import java.util.UUID;

/** A session ended through logout (only when it was still live). Integration event (ADR-024). */
public record LoggedOut(UUID userId, UUID familyId, Instant occurredAt) {
}
