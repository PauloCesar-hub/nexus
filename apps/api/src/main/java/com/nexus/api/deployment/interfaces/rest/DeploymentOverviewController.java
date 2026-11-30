package com.nexus.api.deployment.interfaces.rest;

import com.nexus.api.deployment.application.query.DeploymentOverviewQuery;
import com.nexus.api.shared.security.CurrentPrincipalHolder;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** Latest deployments of the projects the caller can see (ADR-069). */
@RestController
public class DeploymentOverviewController {

    private final DeploymentOverviewQuery query;

    public DeploymentOverviewController(DeploymentOverviewQuery query) {
        this.query = query;
    }

    @GetMapping("/organizations/{organizationId}/deployment-overview")
    public DeploymentOverviewResponse overview(@PathVariable UUID organizationId) {
        UUID caller = CurrentPrincipalHolder.require().userId();
        return DeploymentOverviewResponse.from(query.of(organizationId, caller));
    }
}
