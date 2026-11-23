package com.nexus.api.issue.interfaces.rest;

import com.nexus.api.issue.application.query.ListIssuesCriteria;
import com.nexus.api.issue.application.query.ListIssuesQuery;
import com.nexus.api.shared.interfaces.rest.PageResponse;
import com.nexus.api.shared.security.AuthenticatedPrincipal;
import com.nexus.api.shared.security.CurrentPrincipalHolder;
import java.util.List;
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

    public ProjectIssuesController(ListIssuesQuery listIssuesQuery) {
        this.listIssuesQuery = listIssuesQuery;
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
        return PageResponse.from(listIssuesQuery.list(projectId, caller.userId(), criteria), IssueResponse::from);
    }
}
