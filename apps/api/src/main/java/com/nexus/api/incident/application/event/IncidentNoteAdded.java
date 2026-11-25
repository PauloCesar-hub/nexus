package com.nexus.api.incident.application.event;

import com.nexus.api.shared.application.event.IntegrationEvent;
import java.time.Instant;
import java.util.UUID;

/** A note was added to an incident's timeline (the text is not in the event). Integration event (ADR-024/040): ids and enum names only (never domain types, R6). */
public record IncidentNoteAdded(UUID organizationId, UUID projectId, UUID incidentId, Instant occurredAt)
        implements IntegrationEvent {
}
