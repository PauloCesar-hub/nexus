package com.nexus.api.automation.interfaces.rest;

import com.nexus.api.automation.domain.model.Automation;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** {@code note} is plain text: clients escape it (ADR-016). */
public record AutomationResponse(UUID id, UUID projectId, String name, String trigger, List<String> statuses,
                                 UUID environmentId, String minSeverity, String action, String severity, String note,
                                 boolean enabled, Instant createdAt) {

    static AutomationResponse from(Automation a) {
        return new AutomationResponse(a.id(), a.projectId(), a.name(), a.trigger().name(),
                a.statuses().stream().sorted().toList(), a.conditionEnvironmentId(), a.conditionMinSeverity(),
                a.action().name(), a.actionSeverity(), a.actionNote(), a.enabled(), a.createdAt());
    }
}
