package com.nexus.api.project.application.event;

import com.nexus.api.shared.application.event.IntegrationEvent;
import java.time.Instant;
import java.util.UUID;

/** A project was archived ({@code archived}) or restored. */
public record ProjectArchiveChanged(UUID projectId, boolean archived, UUID by, Instant occurredAt)
        implements IntegrationEvent {
}
