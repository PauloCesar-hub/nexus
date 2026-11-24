package com.nexus.api.project.domain.event;

import java.time.Instant;
import java.util.UUID;

/** A project was archived ({@code archived}) or restored. */
public record ProjectArchiveChanged(UUID projectId, boolean archived, UUID by, Instant occurredAt) {
}
