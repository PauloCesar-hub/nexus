package com.nexus.api.identity.application.event;

import com.nexus.api.shared.application.event.IntegrationEvent;
import java.time.Instant;
import java.util.UUID;

/** The user proved control of their e-mail address. Integration event (ADR-024). */
public record EmailVerified(UUID userId, Instant occurredAt) implements IntegrationEvent {
}
