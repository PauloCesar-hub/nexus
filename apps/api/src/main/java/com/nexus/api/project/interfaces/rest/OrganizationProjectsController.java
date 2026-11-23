package com.nexus.api.project.interfaces.rest;

import com.nexus.api.project.application.query.ListProjectsQuery;
import com.nexus.api.shared.interfaces.rest.PageResponse;
import com.nexus.api.shared.security.AuthenticatedPrincipal;
import com.nexus.api.shared.security.CurrentPrincipalHolder;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET /organizations/{organizationId}/projects} - in the project context
 * (it lists projects) although the path is under organizations (ROADMAP 2.1).
 */
@RestController
public class OrganizationProjectsController {

    private final ListProjectsQuery listProjectsQuery;

    public OrganizationProjectsController(ListProjectsQuery listProjectsQuery) {
        this.listProjectsQuery = listProjectsQuery;
    }

    @GetMapping("/organizations/{organizationId}/projects")
    public PageResponse<ProjectResponse> list(
            @PathVariable UUID organizationId,
            @RequestParam(required = false) Integer limit,
            @RequestParam(required = false) String cursor) {
        AuthenticatedPrincipal caller = CurrentPrincipalHolder.require();
        return PageResponse.from(listProjectsQuery.list(organizationId, caller.userId(), limit, cursor),
                ProjectResponse::from);
    }
}
