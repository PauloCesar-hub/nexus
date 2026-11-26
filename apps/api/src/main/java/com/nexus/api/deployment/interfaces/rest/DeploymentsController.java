package com.nexus.api.deployment.interfaces.rest;

import io.swagger.v3.oas.annotations.responses.ApiResponse;
import com.nexus.api.deployment.application.service.DeploymentService;
import com.nexus.api.shared.interfaces.rest.PageResponse;
import com.nexus.api.shared.security.CurrentPrincipalHolder;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Deployments (ROADMAP 8.2, ADR-039). A request returns 202 with a QUEUED
 * deployment: the work happens on a worker; poll the detail for progress.
 */
@RestController
public class DeploymentsController {

    private final DeploymentService deployments;

    public DeploymentsController(DeploymentService deployments) {
        this.deployments = deployments;
    }

    @ApiResponse(responseCode = "202", description = "Accepted")
    @PostMapping("/projects/{projectId}/environments/{environmentId}/deployments")
    public ResponseEntity<DeploymentResponse> request(@PathVariable UUID projectId, @PathVariable UUID environmentId,
                                                      @Valid @RequestBody RequestDeploymentRequest request) {
        UUID caller = CurrentPrincipalHolder.require().userId();
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(DeploymentResponse.from(
                deployments.request(projectId, environmentId, caller, request.release())));
    }

    @GetMapping("/projects/{projectId}/environments/{environmentId}/deployments")
    public PageResponse<DeploymentResponse> list(@PathVariable UUID projectId, @PathVariable UUID environmentId,
                                                 @RequestParam(required = false) Integer limit,
                                                 @RequestParam(required = false) String cursor) {
        UUID caller = CurrentPrincipalHolder.require().userId();
        return PageResponse.from(deployments.list(projectId, environmentId, caller, limit, cursor),
                DeploymentResponse::from);
    }

    @GetMapping("/projects/{projectId}/deployments/{deploymentId}")
    public DeploymentDetailResponse get(@PathVariable UUID projectId, @PathVariable UUID deploymentId) {
        UUID caller = CurrentPrincipalHolder.require().userId();
        return DeploymentDetailResponse.from(deployments.get(projectId, deploymentId, caller));
    }

    @PostMapping("/projects/{projectId}/deployments/{deploymentId}/cancel")
    public DeploymentDetailResponse cancel(@PathVariable UUID projectId, @PathVariable UUID deploymentId) {
        UUID caller = CurrentPrincipalHolder.require().userId();
        return DeploymentDetailResponse.from(deployments.cancel(projectId, deploymentId, caller));
    }
}
