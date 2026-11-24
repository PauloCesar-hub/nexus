package com.nexus.api.identity.application.event;

import com.nexus.api.shared.application.event.IntegrationEvent;
import java.time.Instant;
import java.util.UUID;

/** A session ended through logout (only when it was still live). Integration event (ADR-024). */
public record LoggedOut(UUID userId, UUID familyId, Instant occurredAt) implements IntegrationEvent {
}
