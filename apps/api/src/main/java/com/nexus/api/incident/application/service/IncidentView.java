package com.nexus.api.incident.application.service;

import com.nexus.api.incident.domain.model.Incident;
import com.nexus.api.incident.domain.model.IncidentStatus;
import java.util.List;

/** An incident and where it may go next (so a UI offers only legal moves). */
public record IncidentView(Incident incident, List<IncidentStatus> allowedTransitions) {
}
