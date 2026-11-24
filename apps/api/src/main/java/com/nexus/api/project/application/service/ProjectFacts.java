package com.nexus.api.project.application.service;

import com.nexus.api.project.domain.model.Project;
import com.nexus.api.project.domain.model.ProjectVisibility;
import java.util.UUID;

/**
 * The immutable project facts every access check needs (ADR-033) - cached,
 * unlike the entity. Changes only through visibility or archive/restore,
 * which invalidate it.
 */
public record ProjectFacts(UUID id, UUID organizationId, String key, ProjectVisibility visibility, boolean archived) {

    static ProjectFacts of(Project project) {
        return new ProjectFacts(project.id(), project.organizationId(), project.key().value(), project.visibility(),
                project.isArchived());
    }
}
