package com.nexus.api.incident.interfaces.rest;

import com.nexus.api.incident.domain.model.AlertRule;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record AlertRuleResponse(UUID id, UUID projectId, UUID environmentId, String metric, String comparator,
                                BigDecimal threshold, String severity, boolean enabled, Instant createdAt) {

    static AlertRuleResponse from(AlertRule r) {
        return new AlertRuleResponse(r.id(), r.projectId(), r.environmentId(), r.metric(), r.comparator().name(),
                r.threshold(), r.severity().name(), r.enabled(), r.createdAt());
    }
}
