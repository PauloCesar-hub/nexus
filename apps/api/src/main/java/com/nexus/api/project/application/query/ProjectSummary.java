package com.nexus.api.project.application.query;

import java.time.Instant;
import java.util.UUID;

/** A project as read-only consumers (the assistant, ADR-050) may see it: no domain type, enum names as strings. */
public record ProjectSummary(UUID id, UUID organizationId, String key, String name, String description,
                             String visibility, boolean archived, Instant createdAt) {
}
