package com.nexus.api.incident.application.query;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * What a project monitors: one alert rule and whether it has an unresolved incident.
 * Sample VALUES are not stored (ADR-040: a sample is evaluated and discarded).
 */
public record MonitoredMetric(String metric, String comparator, BigDecimal threshold, String severity,
                              UUID environmentId, boolean enabled, String openIncidentKey) {
}
