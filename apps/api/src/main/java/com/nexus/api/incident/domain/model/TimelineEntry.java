package com.nexus.api.incident.domain.model;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * One line of an incident's timeline. {@code note} is user text, stored and
 * returned verbatim (ADR-016); {@code metricValue} is the sample that opened it.
 */
public record TimelineEntry(UUID id, TimelineKind kind, IncidentStatus from, IncidentStatus to, String note,
                            BigDecimal metricValue, UUID actorId, Instant occurredAt) {
}
