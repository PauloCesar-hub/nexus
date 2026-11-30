package com.nexus.api.deployment.application.query;

import com.nexus.api.deployment.domain.repository.DeploymentOverviewRepository;
import com.nexus.api.project.application.query.VisibleProjects;
import com.nexus.api.project.application.query.VisibleProjectsQuery;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** {@code GET /organizations/{id}/deployment-overview} (ADR-069). */
@Service
public class DeploymentOverviewQuery {

    static final int MAX_ITEMS = 5;

    private final VisibleProjectsQuery visibleProjects;
    private final DeploymentOverviewRepository deployments;

    public DeploymentOverviewQuery(VisibleProjectsQuery visibleProjects, DeploymentOverviewRepository deployments) {
        this.visibleProjects = visibleProjects;
        this.deployments = deployments;
    }

    @Transactional(readOnly = true)
    public DeploymentOverview of(UUID organizationId, UUID callerId) {
        VisibleProjects projects = visibleProjects.of(organizationId, callerId);
        return new DeploymentOverview(projects, deployments.latest(projects.ids(), MAX_ITEMS));
    }
}
