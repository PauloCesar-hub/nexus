package com.nexus.api.incident.interfaces.rest;

import com.nexus.api.incident.application.query.OrganizationIncidents;
import com.nexus.api.project.application.query.VisibleProject;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** @param complete false: the organization has more visible projects than this list covers */
public record OrganizationIncidentsResponse(boolean complete, List<IncidentOverviewItem> items, String nextCursor) {

    static OrganizationIncidentsResponse from(OrganizationIncidents incidents) {
        Map<UUID, VisibleProject> projects = incidents.projects().byId();
        return new OrganizationIncidentsResponse(incidents.projects().complete(), incidents.page().items().stream()
                .map(incident -> IncidentOverviewItem.from(incident, projects)).toList(), incidents.page().nextCursor());
    }
}
