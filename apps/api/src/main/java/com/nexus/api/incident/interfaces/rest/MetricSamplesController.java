package com.nexus.api.incident.interfaces.rest;

import com.nexus.api.incident.application.service.MetricSampleService;
import com.nexus.api.shared.security.CurrentPrincipalHolder;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Where a monitoring system pushes samples (ROADMAP 8.3, ADR-040). For now it
 * authenticates as a user with write access; service accounts come with
 * observability (Phase 9).
 */
@RestController
public class MetricSamplesController {

    private final MetricSampleService samples;

    public MetricSamplesController(MetricSampleService samples) {
        this.samples = samples;
    }

    @PostMapping("/projects/{projectId}/metric-samples")
    public MetricSampleResponse ingest(@PathVariable UUID projectId, @Valid @RequestBody MetricSampleRequest request) {
        UUID caller = CurrentPrincipalHolder.require().userId();
        return MetricSampleResponse.from(samples.ingest(projectId, caller, request.environmentId(), request.metric(),
                request.value()));
    }
}
