package com.nexus.api.incident.domain.model;

/** Who opened it: a person, or an alert rule breached by a metric sample. */
public enum IncidentSource {
    MANUAL,
    METRIC_RULE
}
