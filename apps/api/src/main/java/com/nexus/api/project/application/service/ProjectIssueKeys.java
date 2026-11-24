package com.nexus.api.project.application.service;

import com.nexus.api.project.domain.model.Project;
import com.nexus.api.project.domain.repository.ProjectRepository;
import com.nexus.api.project.domain.valueobject.ProjectKey;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The project side of human issue keys {@code <KEY>-<number>} (ADR-018): the
 * per-project counter and key lookups, exposed to the issue context through
 * this application service (architecture rule R6). Project keys are
 * immutable - renaming one would break every key already quoted elsewhere.
 */
@Service
public class ProjectIssueKeys {

    private final ProjectRepository projectRepository;

    public ProjectIssueKeys(ProjectRepository projectRepository) {
        this.projectRepository = projectRepository;
    }

    /**
     * MANDATORY: must join the transaction that inserts the issue, so the
     * number exists only if the issue does (rollback returns it).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public int takeNextNumber(UUID projectId) {
        return projectRepository.takeNextIssueNumber(projectId);
    }

    @Transactional(readOnly = true)
    public String keyOf(UUID projectId) {
        return projectRepository.findById(projectId).map(p -> p.key().value())
                .orElseThrow(() -> new IllegalStateException("project " + projectId + " vanished"));
    }

    /** No visibility check here: callers must check access to the ISSUE they resolve. */
    @Transactional(readOnly = true)
    public Optional<UUID> projectIdOf(UUID organizationId, String rawKey) {
        return projectRepository.findByOrganizationIdAndKey(organizationId, ProjectKey.of(rawKey)).map(Project::id);
    }
}
