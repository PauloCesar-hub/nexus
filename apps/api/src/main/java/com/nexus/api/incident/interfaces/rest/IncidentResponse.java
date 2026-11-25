package com.nexus.api.incident.interfaces.rest;

import com.nexus.api.incident.application.service.IncidentView;
import com.nexus.api.incident.domain.model.Incident;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** {@code allowedTransitions} only on the detail and after a change (lists omit it: null). */
public record IncidentResponse(UUID id, String key, UUID projectId, UUID environmentId, String title, String severity,
                               String status, String source, UUID alertRuleId, UUID automationId, UUID openedBy, Instant openedAt,
                               Instant acknowledgedAt, Instant mitigatedAt, Instant resolvedAt, long version,
                               List<String> allowedTransitions) {

    static IncidentResponse from(Incident i) {
        return from(i, null);
    }

    static IncidentResponse from(IncidentView view) {
        return from(view.incident(), view.allowedTransitions().stream().map(Enum::name).sorted().toList());
    }

    private static IncidentResponse from(Incident i, List<String> allowed) {
        return new IncidentResponse(i.id(), i.key(), i.projectId(), i.environmentId(), i.title(), i.severity().name(),
                i.status().name(), i.source().name(), i.alertRuleId(), i.automationId(), i.openedBy(), i.openedAt(), i.acknowledgedAt(),
                i.mitigatedAt(), i.resolvedAt(), i.version(), allowed);
    }
}
