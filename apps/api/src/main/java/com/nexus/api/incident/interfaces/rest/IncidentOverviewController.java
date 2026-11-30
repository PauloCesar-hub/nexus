package com.nexus.api.incident.interfaces.rest;

import com.nexus.api.incident.application.query.IncidentOverviewQuery;
import com.nexus.api.shared.security.CurrentPrincipalHolder;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** Unresolved incidents of the projects the caller can see (ADR-069). */
@RestController
public class IncidentOverviewController {

    private final IncidentOverviewQuery query;

    public IncidentOverviewController(IncidentOverviewQuery query) {
        this.query = query;
    }

    @GetMapping("/organizations/{organizationId}/incident-overview")
    public IncidentOverviewResponse overview(@PathVariable UUID organizationId) {
        UUID caller = CurrentPrincipalHolder.require().userId();
        return IncidentOverviewResponse.from(query.of(organizationId, caller));
    }
}
