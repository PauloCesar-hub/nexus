package com.nexus.api.identity.application.event;

import java.time.Instant;
import java.util.UUID;

/** A user was created on first sign-in through the external OIDC provider (ADR-021). Integration event (ADR-024). */
public record ExternalAccountProvisioned(UUID userId, Instant occurredAt) {
}
