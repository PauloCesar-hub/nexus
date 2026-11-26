package com.nexus.api.project.application.query;

import com.nexus.api.project.application.service.ProjectAccessService;
import com.nexus.api.project.domain.model.Project;
import com.nexus.api.project.domain.repository.ProjectRepository;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Read model for read-only consumers that act for a caller (the assistant, ADR-050).
 * Access is a boolean check: invisible and nonexistent are the same {@code empty()},
 * and nothing is thrown for the caller to catch across a transactional bean.
 */
@Service
public class ProjectSummaryQuery {

    private final ProjectAccessService access;
    private final ProjectRepository projects;

    public ProjectSummaryQuery(ProjectAccessService access, ProjectRepository projects) {
        this.access = access;
        this.projects = projects;
    }

    @Transactional(readOnly = true)
    public Optional<ProjectSummary> forMember(UUID projectId, UUID callerId) {
        if (!access.canSee(projectId, callerId)) {
            return Optional.empty();
        }
        return projects.findById(projectId).map(ProjectSummaryQuery::summary);
    }

    private static ProjectSummary summary(Project p) {
        return new ProjectSummary(p.id(), p.organizationId(), p.key().value(), p.name(), p.description(),
                p.visibility().name(), p.isArchived(), p.createdAt());
    }
}
