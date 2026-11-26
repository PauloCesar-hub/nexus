package com.nexus.api.incident.application.query;

import java.util.UUID;

/** A project's metric in one environment over the window (ADR-052); null stats = no samples in the window. */
public record MetricSeries(String metric, UUID environmentId, Double last, Double min, Double max, Double avg,
                           long samples) {
}
