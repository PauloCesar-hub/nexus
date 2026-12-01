package com.nexus.api.incident.application.query;

import com.nexus.api.incident.domain.model.Incident;
import com.nexus.api.project.application.query.VisibleProjects;
import com.nexus.api.shared.application.pagination.Slice;

/** One page, covering {@code projects} only: what the caller can see. */
public record OrganizationIncidents(VisibleProjects projects, Slice<Incident> page) {
}
