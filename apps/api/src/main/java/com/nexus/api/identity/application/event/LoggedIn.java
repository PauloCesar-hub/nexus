package com.nexus.api.identity.application.event;

import com.nexus.api.shared.application.event.IntegrationEvent;
import java.time.Instant;
import java.util.UUID;

/** A password login succeeded and a session (refresh family) started. Integration event (ADR-024). */
public record LoggedIn(UUID userId, Instant occurredAt) implements IntegrationEvent {
}
