package com.nexus.api.incident.application.query;

import java.time.Instant;
import java.util.UUID;

/** An incident for read-only consumers (ADR-050): enum names as strings, no domain type (R6). */
public record IncidentSummary(String key, String title, String severity, String status, String source,
                              UUID environmentId, Instant openedAt, Instant acknowledgedAt, Instant mitigatedAt,
                              Instant resolvedAt) {
}
