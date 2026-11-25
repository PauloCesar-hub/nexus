package com.nexus.api.incident.domain.model;

/** Where an incident is (ADR-040). Moves only through {@link IncidentTransitions}. */
public enum IncidentStatus {
    OPEN,
    ACKNOWLEDGED,
    INVESTIGATING,
    MITIGATED,
    RESOLVED
}
