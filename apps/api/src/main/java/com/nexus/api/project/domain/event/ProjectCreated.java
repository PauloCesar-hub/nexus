package com.nexus.api.project.domain.event;

import java.time.Instant;
import java.util.UUID;

public record ProjectCreated(UUID organizationId, UUID projectId, String name, String key, Instant occurredAt) {
}
