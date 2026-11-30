package com.nexus.api.incident.application.query;

import com.nexus.api.incident.domain.repository.IncidentOverviewRepository;
import com.nexus.api.project.application.query.VisibleProjects;
import com.nexus.api.project.application.query.VisibleProjectsQuery;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** {@code GET /organizations/{id}/incident-overview} (ADR-069). */
@Service
public class IncidentOverviewQuery {

    static final int MAX_ITEMS = 5;

    private final VisibleProjectsQuery visibleProjects;
    private final IncidentOverviewRepository incidents;

    public IncidentOverviewQuery(VisibleProjectsQuery visibleProjects, IncidentOverviewRepository incidents) {
        this.visibleProjects = visibleProjects;
        this.incidents = incidents;
    }

    @Transactional(readOnly = true)
    public IncidentOverview of(UUID organizationId, UUID callerId) {
        VisibleProjects projects = visibleProjects.of(organizationId, callerId);
        return new IncidentOverview(projects, incidents.countUnresolved(projects.ids()),
                incidents.newestUnresolved(projects.ids(), MAX_ITEMS));
    }
}
