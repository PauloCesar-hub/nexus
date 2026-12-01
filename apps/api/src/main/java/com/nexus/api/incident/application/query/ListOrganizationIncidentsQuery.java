package com.nexus.api.incident.application.query;

import com.nexus.api.incident.domain.repository.IncidentOverviewRepository;
import com.nexus.api.project.application.query.VisibleProjects;
import com.nexus.api.project.application.query.VisibleProjectsQuery;
import com.nexus.api.shared.application.pagination.Pagination;
import com.nexus.api.shared.domain.pagination.Keyset;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@code GET /organizations/{id}/incidents} (ADR-075). The projects are read again for EVERY page,
 * so a cursor never keeps access to a project the caller has lost.
 */
@Service
public class ListOrganizationIncidentsQuery {

    private final VisibleProjectsQuery visibleProjects;
    private final IncidentOverviewRepository incidents;

    public ListOrganizationIncidentsQuery(VisibleProjectsQuery visibleProjects, IncidentOverviewRepository incidents) {
        this.visibleProjects = visibleProjects;
        this.incidents = incidents;
    }

    @Transactional(readOnly = true)
    public OrganizationIncidents list(UUID organizationId, UUID callerId, boolean unresolvedOnly,
                                      Integer requestedLimit, String cursor) {
        VisibleProjects projects = visibleProjects.of(organizationId, callerId);   // the access check, first
        int limit = Pagination.limit(requestedLimit);
        String fingerprint = Pagination.fingerprint("organization-incidents", organizationId, callerId, unresolvedOnly);
        Keyset after = Pagination.decode(cursor, fingerprint);
        return new OrganizationIncidents(projects, Pagination.slice(
                incidents.findPage(organizationId, projects.ids(), unresolvedOnly, after, limit + 1), limit,
                incident -> new Keyset(incident.openedAt(), incident.id()), fingerprint));
    }
}
