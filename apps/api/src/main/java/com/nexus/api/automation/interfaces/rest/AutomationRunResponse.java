package com.nexus.api.automation.interfaces.rest;

import com.nexus.api.automation.domain.model.AutomationRun;
import java.time.Instant;
import java.util.UUID;

public record AutomationRunResponse(UUID id, UUID eventId, String outcome, String reason, UUID incidentId,
                                    Instant at) {

    static AutomationRunResponse from(AutomationRun r) {
        return new AutomationRunResponse(r.id(), r.eventId(), r.outcome().name(), r.reason(), r.incidentId(),
                r.occurredAt());
    }
}
