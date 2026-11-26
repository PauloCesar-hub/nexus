package com.nexus.api.incident.application.query;

import java.util.List;

/**
 * What a project monitors and, when a history store is configured, what its metrics did
 * over {@code window} (ADR-052). {@code valuesAvailable} is false when there is no history
 * store or it did not answer - the rules are still there.
 */
public record MetricsOverview(String window, boolean valuesAvailable, List<MonitoredMetric> rules,
                              List<MetricSeries> series) {
}
