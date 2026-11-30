package com.nexus.api.incident.interfaces.rest;

import java.time.Instant;
import java.util.UUID;

public record IncidentOverviewItem(UUID id, String key, String title, String severity, String status, UUID projectId,
                                   String projectName, Instant openedAt) {
}
