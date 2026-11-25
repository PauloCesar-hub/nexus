package com.nexus.api.deployment.application.service;

import com.nexus.api.deployment.application.event.EnvironmentArchived;
import com.nexus.api.deployment.application.event.EnvironmentCreated;
import com.nexus.api.deployment.application.event.EnvironmentRestored;
import com.nexus.api.deployment.application.event.EnvironmentUpdated;
import com.nexus.api.deployment.domain.model.Environment;
import com.nexus.api.deployment.domain.model.EnvironmentTier;
import com.nexus.api.deployment.domain.repository.EnvironmentRepository;
import com.nexus.api.project.application.service.ProjectAccessService;
import com.nexus.api.project.application.service.ProjectRef;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Environments of a project (ROADMAP 8.1, ADR-038). Anyone who can see the
 * project reads them; managing them needs {@code project.manage} (403) on an
 * active project (409). Every lookup is scoped to the project in the path: an
 * environment id from another project is a plain 404.
 */
@Service
public class EnvironmentService {

    public static final int MAX_PER_PROJECT = 50;

    private final ProjectAccessService projects;
    private final EnvironmentRepository environments;
    private final ApplicationEventPublisher events;

    public EnvironmentService(ProjectAccessService projects, EnvironmentRepository environments,
                              ApplicationEventPublisher events) {
        this.projects = projects;
        this.environments = environments;
        this.events = events;
    }

    @Transactional(readOnly = true)
    public List<Environment> list(UUID projectId, UUID callerId, boolean includeArchived) {
        projects.refForMember(projectId, callerId);
        return environments.findByProject(projectId, includeArchived);
    }

    @Transactional(readOnly = true)
    public Environment get(UUID projectId, UUID environmentId, UUID callerId) {
        projects.refForMember(projectId, callerId);
        return environmentOf(projectId, environmentId);
    }

    /**
     * For other contexts (incidents, ADR-040), AFTER their own project access check:
     * does this environment belong to that project? No access check, no entity handed out.
     */
    @Transactional(readOnly = true)
    public boolean belongsTo(UUID projectId, UUID environmentId) {
        return environments.findById(environmentId).map(e -> e.projectId().equals(projectId)).orElse(false);
    }

    @Transactional
    public Environment create(UUID projectId, UUID callerId, String name, EnvironmentTier tier) {
        ProjectRef project = manageable(projectId, callerId);
        // The project row is locked by requireActive: the count cannot race another create (ADR-013).
        if (environments.countByProject(project.id()) >= MAX_PER_PROJECT) {
            throw new EnvironmentLimitReachedException();
        }
        Environment saved = environments.save(
                Environment.create(project.organizationId(), project.id(), name, tier, Instant.now()));
        events.publishEvent(new EnvironmentCreated(saved.organizationId(), saved.projectId(), saved.id(),
                saved.tier().name(), Instant.now()));
        return saved;
    }

    @Transactional
    public Environment update(UUID projectId, UUID environmentId, UUID callerId, long expectedVersion,
                              String name, EnvironmentTier tier) {
        manageable(projectId, callerId);
        Environment environment = environmentOf(projectId, environmentId);
        if (environment.version() != expectedVersion) {
            throw new EnvironmentVersionConflictException(environment.version());
        }
        environment.update(name, tier, Instant.now());
        Environment saved = environments.save(environment);   // @Version also guards the race after this read
        events.publishEvent(new EnvironmentUpdated(saved.organizationId(), saved.projectId(), saved.id(),
                saved.tier().name(), Instant.now()));
        return saved;
    }

    @Transactional
    public Environment archive(UUID projectId, UUID environmentId, UUID callerId) {
        manageable(projectId, callerId);
        Environment environment = environmentOf(projectId, environmentId);
        if (!environment.archive(Instant.now())) {
            return environment;   // idempotent: already archived, nothing to record
        }
        Environment saved = environments.save(environment);
        events.publishEvent(new EnvironmentArchived(saved.organizationId(), saved.projectId(), saved.id(),
                saved.tier().name(), Instant.now()));
        return saved;
    }

    @Transactional
    public Environment restore(UUID projectId, UUID environmentId, UUID callerId) {
        manageable(projectId, callerId);
        Environment environment = environmentOf(projectId, environmentId);
        if (!environment.restore(Instant.now())) {
            return environment;
        }
        Environment saved = environments.save(environment);
        events.publishEvent(new EnvironmentRestored(saved.organizationId(), saved.projectId(), saved.id(),
                saved.tier().name(), Instant.now()));
        return saved;
    }

    /** 404 if invisible, 403 without project.manage, 409 if the project is archived (ADR-017). */
    private ProjectRef manageable(UUID projectId, UUID callerId) {
        ProjectRef project = projects.refForManager(projectId, callerId);
        projects.requireActive(project.id());
        return project;
    }

    private Environment environmentOf(UUID projectId, UUID environmentId) {
        return environments.findById(environmentId)
                .filter(e -> e.projectId().equals(projectId))
                .orElseThrow(EnvironmentNotFoundException::new);
    }
}
