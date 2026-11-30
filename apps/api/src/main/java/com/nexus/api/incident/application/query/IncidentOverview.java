package com.nexus.api.incident.application.query;

import com.nexus.api.incident.domain.model.Incident;
import com.nexus.api.project.application.query.VisibleProjects;
import java.util.List;

/** Everything here covers {@code projects} only: what the caller can see. */
public record IncidentOverview(VisibleProjects projects, long unresolved, List<Incident> newest) {
}
