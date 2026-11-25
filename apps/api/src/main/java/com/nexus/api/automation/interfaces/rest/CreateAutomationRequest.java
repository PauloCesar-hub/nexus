package com.nexus.api.automation.interfaces.rest;

import jakarta.validation.constraints.NotNull;
import java.util.Set;
import java.util.UUID;

/**
 * Flat on purpose (ADR-042). DEPLOYMENT_FINISHED: {@code statuses} (optional), {@code environmentId}
 * (optional), {@code severity} (required: the incident to open). INCIDENT_OPENED: {@code minSeverity}
 * (optional), {@code note} (required: plain text). A field of the other trigger is a 400.
 */
public record CreateAutomationRequest(@NotNull String name, @NotNull String trigger, Set<String> statuses,
                                      UUID environmentId, String minSeverity, String severity, String note) {
}
