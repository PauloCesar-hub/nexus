package com.nexus.api.deployment.interfaces.rest;

import io.swagger.v3.oas.annotations.responses.ApiResponse;
import com.nexus.api.deployment.application.service.EnvironmentService;
import com.nexus.api.deployment.domain.model.EnvironmentTier;
import com.nexus.api.shared.domain.DomainValidationException;
import com.nexus.api.shared.security.CurrentPrincipalHolder;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Environments of a project (ROADMAP 8.1, ADR-038). Listing is not paginated
 * on purpose: at most {@value EnvironmentService#MAX_PER_PROJECT} per project.
 */
@RestController
@RequestMapping("/projects/{projectId}/environments")
public class EnvironmentsController {

    private final EnvironmentService environments;

    public EnvironmentsController(EnvironmentService environments) {
        this.environments = environments;
    }

    @GetMapping
    public List<EnvironmentResponse> list(@PathVariable UUID projectId,
                                          @RequestParam(defaultValue = "false") boolean includeArchived) {
        UUID caller = CurrentPrincipalHolder.require().userId();
        return environments.list(projectId, caller, includeArchived).stream().map(EnvironmentResponse::from).toList();
    }

    @GetMapping("/{environmentId}")
    public EnvironmentResponse get(@PathVariable UUID projectId, @PathVariable UUID environmentId) {
        UUID caller = CurrentPrincipalHolder.require().userId();
        return EnvironmentResponse.from(environments.get(projectId, environmentId, caller));
    }

    @ApiResponse(responseCode = "201", description = "Created")
    @PostMapping
    public ResponseEntity<EnvironmentResponse> create(@PathVariable UUID projectId,
                                                      @Valid @RequestBody CreateEnvironmentRequest request) {
        UUID caller = CurrentPrincipalHolder.require().userId();
        return ResponseEntity.status(HttpStatus.CREATED).body(EnvironmentResponse.from(
                environments.create(projectId, caller, request.name(), tier(request.tier()))));
    }

    @PatchMapping("/{environmentId}")
    public EnvironmentResponse update(@PathVariable UUID projectId, @PathVariable UUID environmentId,
                                      @Valid @RequestBody UpdateEnvironmentRequest request) {
        UUID caller = CurrentPrincipalHolder.require().userId();
        return EnvironmentResponse.from(environments.update(projectId, environmentId, caller,
                request.expectedVersion(), request.name(), request.tier() == null ? null : tier(request.tier())));
    }

    @PostMapping("/{environmentId}/archive")
    public EnvironmentResponse archive(@PathVariable UUID projectId, @PathVariable UUID environmentId) {
        UUID caller = CurrentPrincipalHolder.require().userId();
        return EnvironmentResponse.from(environments.archive(projectId, environmentId, caller));
    }

    @PostMapping("/{environmentId}/restore")
    public EnvironmentResponse restore(@PathVariable UUID projectId, @PathVariable UUID environmentId) {
        UUID caller = CurrentPrincipalHolder.require().userId();
        return EnvironmentResponse.from(environments.restore(projectId, environmentId, caller));
    }

    /** No echo of the raw input in the message (CLAUDE.md). */
    private static EnvironmentTier tier(String raw) {
        try {
            return EnvironmentTier.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException unknown) {
            throw new DomainValidationException("Environment tier must be DEVELOPMENT, STAGING or PRODUCTION.");
        }
    }
}
