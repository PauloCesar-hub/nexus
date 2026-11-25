package com.nexus.api.incident.interfaces.rest;

import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.util.UUID;

public record MetricSampleRequest(@NotNull String metric, @NotNull BigDecimal value, UUID environmentId) {
}
