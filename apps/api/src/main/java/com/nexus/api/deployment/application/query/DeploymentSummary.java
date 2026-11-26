package com.nexus.api.deployment.application.query;

import java.time.Instant;
import java.util.UUID;

/** A deployment for read-only consumers (ADR-050): enum names as strings, no domain type (R6). */
public record DeploymentSummary(UUID id, String release, String status, String failedStep, Instant createdAt,
                                Instant startedAt, Instant finishedAt) {
}
