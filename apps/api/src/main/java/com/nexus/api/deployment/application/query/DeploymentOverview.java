package com.nexus.api.deployment.application.query;

import com.nexus.api.deployment.domain.model.DeploymentGlance;
import com.nexus.api.project.application.query.VisibleProjects;
import java.util.List;

/** Everything here covers {@code projects} only: what the caller can see. */
public record DeploymentOverview(VisibleProjects projects, List<DeploymentGlance> latest) {
}
