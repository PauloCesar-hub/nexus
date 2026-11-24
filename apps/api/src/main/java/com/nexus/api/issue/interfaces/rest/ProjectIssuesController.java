package com.nexus.api.issue.interfaces.rest;

import com.nexus.api.issue.application.query.IssueLabels;
import com.nexus.api.issue.application.query.ListIssuesCriteria;
import com.nexus.api.issue.application.query.ListIssuesQuery;
import com.nexus.api.issue.application.query.ListTrashQuery;
import com.nexus.api.issue.domain.model.Issue;
import com.nexus.api.issue.domain.model.Label;
import com.nexus.api.project.application.service.ProjectIssueKeys;
import com.nexus.api.shared.application.pagination.Slice;
import com.nexus.api.shared.interfaces.rest.PageResponse;
import com.nexus.api.shared.security.AuthenticatedPrincipal;
import com.nexus.api.shared.security.CurrentPrincipalHolder;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET /projects/{projectId}/issues} - lives in the issue context (it
 * lists issues) even though the path is under projects (ROADMAP 2.1, ADR-012).
 *
 * <p>Query parameters: {@code status} and {@code priority} (repeatable),
 * {@code assigneeId}, {@code sort} ({@code -createdAt} default, {@code createdAt},
 * {@code updatedAt}, {@code -updatedAt}), {@code limit} (1-100, default 20),
 * {@code cursor} (from the previous page's {@code nextCursor}).
 */
@RestController
public class ProjectIssuesController {

    private final ListIssuesQuery listIssuesQuery;
    private final ListTrashQuery listTrashQuery;
    private final IssueLabels issueLabels;
    private final ProjectIssueKeys projectIssueKeys;

    public ProjectIssuesController(ListIssuesQuery listIssuesQuery, ListTrashQuery listTrashQuery,
                                   IssueLabels issueLabels, ProjectIssueKeys projectIssueKeys) {
        this.listIssuesQuery = listIssuesQuery;
        this.listTrashQuery = listTrashQuery;
        this.issueLabels = issueLabels;
        this.projectIssueKeys = projectIssueKeys;
    }

    @GetMapping("/projects/{projectId}/issues")
    public PageResponse<IssueResponse> list(
            @PathVariable UUID projectId,
            @RequestParam(name = "status", required = false) List<String> statuses,
            @RequestParam(name = "priority", required = false) List<String> priorities,
            @RequestParam(required = false) UUID assigneeId,
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) Integer limit,
            @RequestParam(required = false) String cursor) {
        AuthenticatedPrincipal caller = CurrentPrincipalHolder.require();
        var criteria = new ListIssuesCriteria(statuses, priorities, assigneeId, sort, limit, cursor);
        Slice<Issue> page = listIssuesQuery.list(projectId, caller.userId(), criteria);
        // One label query for the whole page, never one per issue (ADR-016).
        Map<UUID, List<Label>> labels = issueLabels.of(page.items().stream().map(Issue::id).toList());
        String projectKey = projectIssueKeys.keyOf(projectId);   // one lookup: the whole page is one project
        return PageResponse.from(page, issue -> IssueResponse.from(issue, projectKey, labels.get(issue.id())));
    }

    /** Trashed issues of a project: project managers only (ADR-017). */
    @GetMapping("/projects/{projectId}/issues/trash")
    public PageResponse<IssueResponse> trash(@PathVariable UUID projectId,
                                             @RequestParam(required = false) Integer limit,
                                             @RequestParam(required = false) String cursor) {
        AuthenticatedPrincipal caller = CurrentPrincipalHolder.require();
        Slice<Issue> page = listTrashQuery.list(projectId, caller.userId(), limit, cursor);
        Map<UUID, List<Label>> labels = issueLabels.of(page.items().stream().map(Issue::id).toList());
        String projectKey = projectIssueKeys.keyOf(projectId);   // one lookup: the whole page is one project
        return PageResponse.from(page, issue -> IssueResponse.from(issue, projectKey, labels.get(issue.id())));
    }
}
