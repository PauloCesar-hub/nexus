package com.nexus.api.deployment.interfaces.rest;

import com.nexus.api.deployment.domain.model.Environment;
import java.time.Instant;
import java.util.UUID;

public record EnvironmentResponse(UUID id, UUID projectId, String name, String tier, boolean archived,
                                  Instant archivedAt, Instant createdAt, Instant updatedAt, long version) {

    static EnvironmentResponse from(Environment e) {
        return new EnvironmentResponse(e.id(), e.projectId(), e.name(), e.tier().name(), e.archived(),
                e.archivedAt(), e.createdAt(), e.updatedAt(), e.version());
    }
}
