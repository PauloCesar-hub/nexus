package com.nexus.api.identity.application.event;

import com.nexus.api.shared.application.event.IntegrationEvent;
import java.time.Instant;
import java.util.UUID;

/**
 * Raised after a user successfully registers.
 *
 * <p>Published in-process today (via Spring's {@code ApplicationEventPublisher},
 * see {@code RegisterUserService}) per ADR-001. This is a deliberate
 * simplification: it is not yet collected on the aggregate and persisted
 * transactionally alongside the {@code users} row. When the Outbox pattern
 * lands (project brief, section 14), this event either gets promoted to an
 * aggregate-collected event + outbox row, or a dedicated ADR explains why
 * not. Don't assume today's in-process publish survives a process crash
 * between the DB commit and the publish - it doesn't, and that gap is the
 * whole reason the Outbox pattern exists.
 */
public record UserRegistered(UUID userId, String email, Instant occurredAt) implements IntegrationEvent {
}
