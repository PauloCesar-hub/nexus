package com.nexus.api.project.interfaces.rest;

import com.nexus.api.project.domain.model.Project;
import java.time.Instant;
import java.util.UUID;

public record ProjectResponse(
        UUID id, UUID organizationId, String name, String key, String description, String visibility,
        boolean archived, Instant createdAt, String repositoryUrl) {

    public static ProjectResponse from(Project project) {
        return new ProjectResponse(project.id(), project.organizationId(), project.name(), project.key().value(),
                project.description(), project.visibility().name(), project.isArchived(), project.createdAt(),
                project.repositoryUrl() == null ? null : project.repositoryUrl().value());
    }
}
