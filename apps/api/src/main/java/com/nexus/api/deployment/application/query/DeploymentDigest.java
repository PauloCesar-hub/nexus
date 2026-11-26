package com.nexus.api.deployment.application.query;

import com.nexus.api.deployment.domain.model.Deployment;
import com.nexus.api.deployment.domain.model.Environment;
import com.nexus.api.deployment.domain.repository.DeploymentRepository;
import com.nexus.api.deployment.domain.repository.EnvironmentRepository;
import com.nexus.api.project.application.service.ProjectAccessService;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Recent deployments per environment for read-only consumers acting for a caller (the
 * assistant, ADR-050). Project visibility, checked with a boolean: a refusal is
 * {@code empty()}, the same for "not visible" and "does not exist".
 */
@Service
public class DeploymentDigest {

    public static final int MAX_PER_ENVIRONMENT = 10;
    public static final int MAX_ENVIRONMENTS = 10;

    private final ProjectAccessService access;
    private final EnvironmentRepository environments;
    private final DeploymentRepository deployments;

    public DeploymentDigest(ProjectAccessService access, EnvironmentRepository environments,
                            DeploymentRepository deployments) {
        this.access = access;
        this.environments = environments;
        this.deployments = deployments;
    }

    /**
     * Active environments of the project ({@code environmentName} null = all, at most
     * {@link #MAX_ENVIRONMENTS}; otherwise the one with that name, case-insensitive),
     * each with its latest deployments.
     */
    @Transactional(readOnly = true)
    public Optional<List<EnvironmentDeployments>> recent(UUID projectId, UUID callerId, String environmentName,
                                                         int perEnvironment) {
        if (!access.canSee(projectId, callerId)) {
            return Optional.empty();
        }
        int limit = Math.clamp(perEnvironment, 1, MAX_PER_ENVIRONMENT);
        String wanted = environmentName == null ? null : environmentName.strip().toLowerCase(Locale.ROOT);
        return Optional.of(environments.findByProject(projectId, false).stream()
                .filter(e -> wanted == null || e.name().toLowerCase(Locale.ROOT).equals(wanted))
                .limit(MAX_ENVIRONMENTS)
                .map(e -> withDeployments(e, limit))
                .toList());
    }

    private EnvironmentDeployments withDeployments(Environment environment, int limit) {
        return new EnvironmentDeployments(environment.id(), environment.name(), environment.tier().name(),
                deployments.findPage(environment.id(), null, limit).stream().map(DeploymentDigest::summary).toList());
    }

    private static DeploymentSummary summary(Deployment d) {
        return new DeploymentSummary(d.id(), d.release(), d.status().name(),
                d.failedStep() == null ? null : d.failedStep().name(), d.createdAt(), d.startedAt(), d.finishedAt());
    }
}
