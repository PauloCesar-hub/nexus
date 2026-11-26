package com.nexus.api.incident.infrastructure.history;

import com.nexus.api.incident.domain.model.MetricSeriesSummary;
import com.nexus.api.incident.domain.repository.MetricHistory;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** {@code nexus.metrics.history.store=none} (the default): samples are evaluated and discarded (ADR-040). */
final class NoMetricHistory implements MetricHistory {

    @Override
    public void record(UUID organizationId, UUID projectId, UUID environmentId, String metric, BigDecimal value,
                       Instant at) {
        // nothing kept
    }

    @Override
    public Optional<List<MetricSeriesSummary>> summarize(UUID organizationId, UUID projectId, String metric,
                                                         Duration window) {
        return Optional.empty();
    }
}
