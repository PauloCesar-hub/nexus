package com.nexus.api.project.application.event;

import com.nexus.api.shared.application.event.IntegrationEvent;
import java.time.Instant;
import java.util.UUID;

public record ProjectCreated(UUID organizationId, UUID projectId, String name, String key, Instant occurredAt)
        implements IntegrationEvent {
}
