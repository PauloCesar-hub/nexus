package com.nexus.api.project.application.event;

import com.nexus.api.shared.application.event.IntegrationEvent;
import java.time.Instant;
import java.util.UUID;

/** A user was added to ({@code added}) or removed from a project; {@code by} is the actor. */
public record ProjectMembershipChanged(UUID projectId, UUID userId, boolean added, UUID by, Instant occurredAt)
        implements IntegrationEvent {
}
