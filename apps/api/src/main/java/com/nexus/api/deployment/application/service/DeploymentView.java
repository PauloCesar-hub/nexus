package com.nexus.api.deployment.application.service;

import com.nexus.api.deployment.domain.model.Deployment;
import com.nexus.api.deployment.domain.model.DeploymentTransition;
import java.util.List;

/** A deployment and its timeline (oldest first). */
public record DeploymentView(Deployment deployment, List<DeploymentTransition> timeline) {
}
