package com.nexus.api.incident.interfaces.rest;

import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.util.UUID;

/** e.g. {@code {"metric":"error_rate","comparator":"GT","threshold":5,"severity":"SEV2"}}. */
public record CreateAlertRuleRequest(@NotNull String metric, @NotNull String comparator, @NotNull BigDecimal threshold,
                                     @NotNull String severity, UUID environmentId) {
}
