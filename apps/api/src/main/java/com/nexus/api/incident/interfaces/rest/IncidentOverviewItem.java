package com.nexus.api.incident.interfaces.rest;

import com.nexus.api.incident.domain.model.Incident;
import com.nexus.api.project.application.query.VisibleProject;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

public record IncidentOverviewItem(UUID id, String key, String title, String severity, String status, UUID projectId,
                                   String projectName, Instant openedAt) {

    static IncidentOverviewItem from(Incident i, Map<UUID, VisibleProject> projects) {
        return new IncidentOverviewItem(i.id(), i.key(), i.title(), i.severity().name(), i.status().name(),
                i.projectId(), projects.get(i.projectId()).name(), i.openedAt());
    }
}
