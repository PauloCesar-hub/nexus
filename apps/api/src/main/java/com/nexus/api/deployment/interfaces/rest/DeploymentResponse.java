package com.nexus.api.deployment.interfaces.rest;

import com.nexus.api.deployment.domain.model.Deployment;
import java.time.Instant;
import java.util.UUID;

public record DeploymentResponse(UUID id, UUID projectId, UUID environmentId, String release, String status,
                                 String failedStep, UUID rollbackTargetId, UUID requestedBy, Instant createdAt,
                                 Instant startedAt, Instant finishedAt) {

    static DeploymentResponse from(Deployment d) {
        return new DeploymentResponse(d.id(), d.projectId(), d.environmentId(), d.release(), d.status().name(),
                d.failedStep() == null ? null : d.failedStep().name(), d.rollbackTargetId(), d.requestedBy(),
                d.createdAt(), d.startedAt(), d.finishedAt());
    }
}
