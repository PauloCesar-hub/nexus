package com.nexus.api.deployment.application.service;

import com.nexus.api.deployment.application.event.DeploymentRequested;
import com.nexus.api.deployment.application.event.DeploymentStatusChanged;
import com.nexus.api.deployment.domain.model.Deployment;
import com.nexus.api.deployment.domain.model.DeploymentStatus;
import com.nexus.api.deployment.domain.model.Environment;
import com.nexus.api.deployment.domain.model.EnvironmentArchivedException;
import com.nexus.api.deployment.domain.model.EnvironmentTier;
import com.nexus.api.deployment.domain.repository.DeploymentRepository;
import com.nexus.api.deployment.domain.repository.EnvironmentRepository;
import com.nexus.api.project.application.service.ProjectAccessService;
import com.nexus.api.project.application.service.ProjectRef;
import com.nexus.api.shared.application.pagination.Pagination;
import com.nexus.api.shared.application.pagination.Slice;
import com.nexus.api.shared.domain.pagination.Keyset;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Requesting, reading and cancelling deployments (ROADMAP 8.2, ADR-039). The
 * work itself is done by {@link DeploymentRunner} on a worker, after commit,
 * through the outbox: a request returns at once (202) with a QUEUED deployment.
 *
 * <p>Who may deploy depends on the environment's TIER: PRODUCTION needs
 * {@code project.manage}; the others, anyone who can write to the project.
 * Every check starts with project visibility, so another tenant's ids are 404.
 */
@Service
public class DeploymentService {

    private final ProjectAccessService projects;
    private final EnvironmentRepository environments;
    private final DeploymentRepository deployments;
    private final ApplicationEventPublisher events;

    public DeploymentService(ProjectAccessService projects, EnvironmentRepository environments,
                             DeploymentRepository deployments, ApplicationEventPublisher events) {
        this.projects = projects;
        this.environments = environments;
        this.deployments = deployments;
        this.events = events;
    }

    @Transactional
    public Deployment request(UUID projectId, UUID environmentId, UUID callerId, String release) {
        ProjectRef project = projects.refForMember(projectId, callerId);                // 404
        Environment environment = environmentOf(project.id(), environmentId);           // 404
        if (environment.tier() == EnvironmentTier.PRODUCTION) {
            projects.refForManager(project.id(), callerId);                             // 403
        }
        projects.requireActive(project.id());                                           // 409 project_archived
        if (environment.archived()) {
            throw new EnvironmentArchivedException();                                   // 409
        }
        Instant now = Instant.now();
        Deployment deployment = deployments.insert(Deployment.request(project.organizationId(), project.id(),
                environment.id(), release, callerId, now));                             // 409 deployment_in_progress
        events.publishEvent(new DeploymentRequested(deployment.organizationId(), deployment.projectId(),
                deployment.environmentId(), deployment.id(), now));
        return deployment;
    }

    @Transactional(readOnly = true)
    public DeploymentView get(UUID projectId, UUID deploymentId, UUID callerId) {
        projects.refForMember(projectId, callerId);
        Deployment deployment = deploymentOf(projectId, deploymentId);
        return new DeploymentView(deployment, deployments.timeline(deployment.id()));
    }

    @Transactional(readOnly = true)
    public Slice<Deployment> list(UUID projectId, UUID environmentId, UUID callerId, Integer requestedLimit,
                                  String cursor) {
        projects.refForMember(projectId, callerId);
        Environment environment = environmentOf(projectId, environmentId);
        int limit = Pagination.limit(requestedLimit);
        String fingerprint = Pagination.fingerprint("deployments", environment.id());
        Keyset after = Pagination.decode(cursor, fingerprint);
        List<Deployment> page = deployments.findPage(environment.id(), after, limit + 1);
        return Pagination.slice(page, limit, d -> new Keyset(d.createdAt(), d.id()), fingerprint);
    }

    /**
     * The escape hatch: stops tracking a deployment (e.g. its worker event went
     * to the dead-letter queue and it would block the environment forever).
     * Locks the row, so a step finishing at the same moment cannot also win.
     * Cancelling does NOT undo what a step already did to the environment.
     */
    @Transactional
    public DeploymentView cancel(UUID projectId, UUID deploymentId, UUID callerId) {
        projects.refForMember(projectId, callerId);                                     // 404
        Deployment deployment = deploymentOf(projectId, deploymentId);                  // 404
        if (!deployment.requestedBy().equals(callerId) && !projects.canManage(projectId, callerId)) {
            throw new DeploymentForbiddenException();                                   // 403
        }
        DeploymentStatus current = deployments.lockStatus(deployment.id()).orElseThrow(DeploymentNotFoundException::new);
        if (current.isTerminal()) {
            throw new DeploymentFinishedException();                                    // 409
        }
        Instant now = Instant.now();
        deployments.transition(deployment.id(), current, DeploymentStatus.CANCELLED, null, null, now);
        events.publishEvent(new DeploymentStatusChanged(deployment.organizationId(), deployment.projectId(),
                deployment.environmentId(), deployment.id(), current.name(), DeploymentStatus.CANCELLED.name(), null,
                now));
        return new DeploymentView(deployments.findById(deployment.id()).orElseThrow(),
                deployments.timeline(deployment.id()));
    }

    private Environment environmentOf(UUID projectId, UUID environmentId) {
        return environments.findById(environmentId)
                .filter(e -> e.projectId().equals(projectId))
                .orElseThrow(EnvironmentNotFoundException::new);
    }

    private Deployment deploymentOf(UUID projectId, UUID deploymentId) {
        return deployments.findById(deploymentId)
                .filter(d -> d.projectId().equals(projectId))
                .orElseThrow(DeploymentNotFoundException::new);
    }
}
