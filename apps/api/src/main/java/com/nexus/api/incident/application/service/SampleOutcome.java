package com.nexus.api.incident.application.service;

import com.nexus.api.incident.domain.model.Incident;
import java.util.UUID;

/** A rule the sample breached, and its incident: newly opened, or the one already open for it. */
public record SampleOutcome(UUID alertRuleId, Incident incident, boolean newlyOpened) {
}
