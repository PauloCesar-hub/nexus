package com.nexus.api.identity.application.event;

import com.nexus.api.shared.application.event.IntegrationEvent;
import java.time.Instant;
import java.util.UUID;

/** A rotated refresh token was presented again: the session was revoked (likely theft, ADR-020). Integration event (ADR-024). */
public record RefreshTokenReuseDetected(UUID userId, UUID familyId, Instant occurredAt)
        implements IntegrationEvent {
}
