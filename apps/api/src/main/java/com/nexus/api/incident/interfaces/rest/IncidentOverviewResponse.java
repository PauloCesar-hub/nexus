package com.nexus.api.incident.interfaces.rest;

import com.nexus.api.incident.application.query.IncidentOverview;
import com.nexus.api.project.application.query.VisibleProject;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * @param complete   false: the organization has more visible projects than an overview covers
 * @param unresolved all unresolved incidents; {@code newest} has the first few
 */
public record IncidentOverviewResponse(boolean complete, long unresolved, List<IncidentOverviewItem> newest) {

    static IncidentOverviewResponse from(IncidentOverview overview) {
        Map<UUID, VisibleProject> projects = overview.projects().byId();
        return new IncidentOverviewResponse(overview.projects().complete(), overview.unresolved(),
                overview.newest().stream().map(i -> new IncidentOverviewItem(i.id(), i.key(), i.title(),
                        i.severity().name(), i.status().name(), i.projectId(), projects.get(i.projectId()).name(),
                        i.openedAt())).toList());
    }
}
