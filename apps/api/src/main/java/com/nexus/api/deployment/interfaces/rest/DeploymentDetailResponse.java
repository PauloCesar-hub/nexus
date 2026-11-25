package com.nexus.api.deployment.interfaces.rest;

import com.nexus.api.deployment.application.service.DeploymentView;
import java.time.Instant;
import java.util.List;

/** A deployment plus its timeline, oldest first ({@code from} is null for the request). */
public record DeploymentDetailResponse(DeploymentResponse deployment, List<Step> timeline) {

    public record Step(String from, String to, Instant at) {
    }

    static DeploymentDetailResponse from(DeploymentView view) {
        return new DeploymentDetailResponse(DeploymentResponse.from(view.deployment()), view.timeline().stream()
                .map(t -> new Step(t.from() == null ? null : t.from().name(), t.to().name(), t.occurredAt()))
                .toList());
    }
}
