package com.nexus.api.deployment.interfaces.rest;

import com.nexus.api.deployment.application.query.DeploymentOverview;
import com.nexus.api.project.application.query.VisibleProject;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** @param complete false: the organization has more visible projects than an overview covers */
public record DeploymentOverviewResponse(boolean complete, List<DeploymentOverviewItem> latest) {

    static DeploymentOverviewResponse from(DeploymentOverview overview) {
        Map<UUID, VisibleProject> projects = overview.projects().byId();
        return new DeploymentOverviewResponse(overview.projects().complete(),
                overview.latest().stream().map(d -> new DeploymentOverviewItem(d.id(), d.release(), d.status().name(),
                        d.environmentId(), d.environmentName(), d.projectId(), projects.get(d.projectId()).name(),
                        d.createdAt())).toList());
    }
}
