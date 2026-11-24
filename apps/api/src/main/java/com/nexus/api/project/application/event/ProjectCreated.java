package com.nexus.api.project.application.event;

import java.time.Instant;
import java.util.UUID;

public record ProjectCreated(UUID organizationId, UUID projectId, String name, String key, Instant occurredAt) {
}
