package com.nexus.api.incident.domain.event;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * A sample passed validation and its rules were evaluated (ADR-052). Domain event, consumed
 * AFTER COMMIT to keep its history - a rolled-back ingest leaves no history behind.
 */
public record MetricSampleAccepted(UUID organizationId, UUID projectId, UUID environmentId, String metric,
                                   BigDecimal value, Instant at) {
}
