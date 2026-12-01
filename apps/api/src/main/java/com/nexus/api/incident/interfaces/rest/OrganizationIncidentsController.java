package com.nexus.api.incident.interfaces.rest;

import com.nexus.api.incident.application.query.ListOrganizationIncidentsQuery;
import com.nexus.api.shared.security.CurrentPrincipalHolder;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Every incident in the active projects the caller can see, newest first (ADR-075). */
@RestController
public class OrganizationIncidentsController {

    private final ListOrganizationIncidentsQuery query;

    public OrganizationIncidentsController(ListOrganizationIncidentsQuery query) {
        this.query = query;
    }

    @GetMapping("/organizations/{organizationId}/incidents")
    public OrganizationIncidentsResponse list(@PathVariable UUID organizationId,
                                              @RequestParam(defaultValue = "false") boolean unresolvedOnly,
                                              @RequestParam(required = false) Integer limit,
                                              @RequestParam(required = false) String cursor) {
        UUID caller = CurrentPrincipalHolder.require().userId();
        return OrganizationIncidentsResponse.from(query.list(organizationId, caller, unresolvedOnly, limit, cursor));
    }
}
