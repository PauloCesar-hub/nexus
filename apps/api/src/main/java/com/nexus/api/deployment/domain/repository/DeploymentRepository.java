package com.nexus.api.deployment.domain.repository;

import com.nexus.api.deployment.domain.model.Deployment;
import com.nexus.api.deployment.domain.model.DeploymentStatus;
import com.nexus.api.deployment.domain.model.DeploymentStep;
import com.nexus.api.deployment.domain.model.DeploymentTransition;
import com.nexus.api.shared.domain.pagination.Keyset;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DeploymentRepository {

    /**
     * Inserts a new (QUEUED) deployment and its first timeline line; flushes.
     *
     * @throws com.nexus.api.deployment.application.service.DeploymentInProgressException
     *         if the environment already has one in flight (uq_deployments_active_environment)
     */
    Deployment insert(Deployment deployment);

    Optional<Deployment> findById(UUID id);

    /**
     * THE only way a deployment changes (ADR-039): {@code UPDATE ... WHERE id = ? AND status = from}.
     * Also records the timeline line. {@code failedStep} is kept if already set (the FIRST failure
     * is the interesting one); {@code rollbackTargetId} is set when given.
     *
     * @return false if the deployment was no longer in {@code from} (another worker or a cancel won)
     */
    boolean transition(UUID id, DeploymentStatus from, DeploymentStatus to, DeploymentStep failedStep,
                       UUID rollbackTargetId, Instant now);

    /** SELECT ... FOR UPDATE: the status, locked until commit (cancel vs a running step). */
    Optional<DeploymentStatus> lockStatus(UUID id);

    /** The environment's latest SUCCEEDED deployment other than {@code excluding}: what a rollback restores. */
    Optional<Deployment> lastSucceeded(UUID environmentId, UUID excluding);

    /** Newest first, keyset on (created_at, id) (ADR-012). */
    List<Deployment> findPage(UUID environmentId, Keyset after, int fetchSize);

    List<DeploymentTransition> timeline(UUID deploymentId);
}
