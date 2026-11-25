package com.nexus.api.incident.interfaces.rest;

import com.nexus.api.incident.domain.model.TimelineEntry;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** {@code note} is plain text: clients escape it (ADR-016). */
public record TimelineEntryResponse(UUID id, String kind, String from, String to, String note, BigDecimal metricValue,
                                    UUID actorId, Instant at) {

    static TimelineEntryResponse from(TimelineEntry e) {
        return new TimelineEntryResponse(e.id(), e.kind().name(), e.from() == null ? null : e.from().name(),
                e.to() == null ? null : e.to().name(), e.note(), e.metricValue(), e.actorId(), e.occurredAt());
    }
}
