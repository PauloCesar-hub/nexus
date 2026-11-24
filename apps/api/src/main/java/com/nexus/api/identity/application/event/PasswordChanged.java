package com.nexus.api.identity.application.event;

import com.nexus.api.shared.application.event.IntegrationEvent;
import java.time.Instant;
import java.util.UUID;

/** The password was changed - by the user (current password) or through a reset link. Integration event (ADR-024). */
public record PasswordChanged(UUID userId, boolean viaReset, Instant occurredAt) implements IntegrationEvent {
}
