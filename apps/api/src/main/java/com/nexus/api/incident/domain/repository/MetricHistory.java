package com.nexus.api.incident.domain.repository;

import com.nexus.api.incident.domain.model.MetricSeriesSummary;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Where tenant metric samples are kept for reading back (ADR-052) - NOT the operational
 * database. Partitioned by ORGANIZATION (the tenant), always given by the caller from a
 * server-side scope, never from a client or a model.
 */
public interface MetricHistory {

    /** Best effort: a failure loses the sample's history, never the sample's rule evaluation. */
    void record(UUID organizationId, UUID projectId, UUID environmentId, String metric, BigDecimal value,
                Instant at);

    /**
     * The project's series of {@code metric} over the last {@code window}, one per environment.
     * {@code empty()} = history unavailable (not configured, or the store did not answer).
     */
    Optional<List<MetricSeriesSummary>> summarize(UUID organizationId, UUID projectId, String metric,
                                                  Duration window);
}
