package com.nexus.api.issue.interfaces.rest;

import com.nexus.api.issue.application.query.IssueByKeyQuery;
import com.nexus.api.issue.application.query.IssueLabels;
import com.nexus.api.issue.domain.model.Issue;
import com.nexus.api.project.application.service.ProjectIssueKeys;
import com.nexus.api.shared.security.CurrentPrincipalHolder;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** Look an issue up by its human key, e.g. {@code GET /organizations/{orgId}/issues/NEXUS-123} (ADR-018). */
@RestController
public class IssueByKeyController {

    private final IssueByKeyQuery issueByKeyQuery;
    private final IssueLabels issueLabels;
    private final ProjectIssueKeys projectIssueKeys;

    public IssueByKeyController(IssueByKeyQuery issueByKeyQuery, IssueLabels issueLabels,
                                ProjectIssueKeys projectIssueKeys) {
        this.issueByKeyQuery = issueByKeyQuery;
        this.issueLabels = issueLabels;
        this.projectIssueKeys = projectIssueKeys;
    }

    @GetMapping("/organizations/{organizationId}/issues/{key}")
    public IssueResponse byKey(@PathVariable UUID organizationId, @PathVariable String key) {
        UUID caller = CurrentPrincipalHolder.require().userId();
        Issue issue = issueByKeyQuery.find(organizationId, key, caller);
        return IssueResponse.from(issue, projectIssueKeys.keyOf(issue.projectId()),
                issueLabels.of(List.of(issue.id())).get(issue.id()));
    }
}
