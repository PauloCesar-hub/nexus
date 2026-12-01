package com.nexus.api.project.application.event;

import com.nexus.api.shared.application.event.IntegrationEvent;
import java.time.Instant;
import java.util.UUID;

/** A project's repository link was set or replaced ({@code linked}), or removed. Never the address itself. */
public record ProjectRepositoryChanged(UUID projectId, boolean linked, UUID by, Instant occurredAt)
        implements IntegrationEvent {
}
