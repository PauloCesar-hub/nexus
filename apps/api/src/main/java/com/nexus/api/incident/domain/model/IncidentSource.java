package com.nexus.api.incident.domain.model;

/** Who opened it: a person, an alert rule breached by a metric sample, or an automation (ADR-042). */
public enum IncidentSource {
    MANUAL,
    METRIC_RULE,
    AUTOMATION,
    /** A Prometheus alert delivered by Alertmanager (ROADMAP 9.4, ADR-047). */
    ALERTMANAGER
}
