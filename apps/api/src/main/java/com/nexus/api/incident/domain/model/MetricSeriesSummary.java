package com.nexus.api.incident.domain.model;

import java.util.UUID;

/**
 * One series of a project's metric over a window (ADR-052): the samples the tenant pushed,
 * summarised. {@code environmentId} is null for samples sent without an environment.
 */
public record MetricSeriesSummary(String metric, UUID environmentId, Double last, Double min, Double max,
                                  Double avg, long samples) {
}
