package com.nexus.api.issue.interfaces.rest;

import com.nexus.api.issue.application.query.IssueOverviewQuery;
import com.nexus.api.shared.security.CurrentPrincipalHolder;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** Issue totals, the caller's open issues and recent changes, over the projects they can see (ADR-069). */
@RestController
public class IssueOverviewController {

    private final IssueOverviewQuery query;

    public IssueOverviewController(IssueOverviewQuery query) {
        this.query = query;
    }

    @GetMapping("/organizations/{organizationId}/issue-overview")
    public IssueOverviewResponse overview(@PathVariable UUID organizationId) {
        UUID caller = CurrentPrincipalHolder.require().userId();
        return IssueOverviewResponse.from(query.of(organizationId, caller));
    }
}
