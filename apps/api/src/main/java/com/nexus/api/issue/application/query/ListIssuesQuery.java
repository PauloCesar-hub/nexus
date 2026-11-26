package com.nexus.api.issue.application.query;

import com.nexus.api.issue.domain.model.Issue;
import com.nexus.api.issue.domain.model.IssuePriority;
import com.nexus.api.issue.domain.model.IssueStatus;
import com.nexus.api.issue.domain.repository.IssueRepository;
import com.nexus.api.issue.domain.valueobject.IssueListFilter;
import com.nexus.api.project.application.service.ProjectAccessService;
import com.nexus.api.shared.application.pagination.Pagination;
import com.nexus.api.shared.domain.pagination.Keyset;
import com.nexus.api.shared.domain.pagination.TimeSort;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@code GET /projects/{id}/issues} (ROADMAP 2.1, ADR-012): keyset-paginated,
 * filterable by status / priority / assignee, sortable by created or updated
 * time. Tenant check first - a project the caller cannot see is the same 404
 * as one that does not exist.
 */
@Service
public class ListIssuesQuery {

    private final ProjectAccessService projectAccessService;
    private final IssueRepository issueRepository;

    public ListIssuesQuery(ProjectAccessService projectAccessService, IssueRepository issueRepository) {
        this.projectAccessService = projectAccessService;
        this.issueRepository = issueRepository;
    }

    @Transactional(readOnly = true)
    public ProjectIssuePage list(UUID projectId, UUID callerId, ListIssuesCriteria criteria) {
        String projectKey = projectAccessService.refForMember(projectId, callerId).key();

        TimeSort sort = TimeSort.parse(criteria.sort(), TimeSort.CREATED_AT_DESC);
        Set<IssueStatus> statuses = parseAll(criteria.statuses(), IssueStatus::parse, IssueStatus.class);
        Set<IssuePriority> priorities = parseAll(criteria.priorities(), IssuePriority::parse, IssuePriority.class);
        int limit = Pagination.limit(criteria.limit());
        String text = IssueListFilter.validText(criteria.q());

        // EnumSets iterate in declaration order, so the fingerprint does not
        // depend on the order the client listed the filter values in.
        String fingerprint = Pagination.fingerprint(
                "issues", projectId, sort, statuses, priorities, criteria.assigneeId(), text);
        Keyset after = Pagination.decode(criteria.cursor(), fingerprint);

        List<Issue> fetched = issueRepository.findPage(
                new IssueListFilter(projectId, statuses, priorities, criteria.assigneeId(), text), sort, after, limit + 1);

        Function<Issue, Keyset> keyOf = sort.byUpdatedAt()
                ? issue -> new Keyset(issue.updatedAt(), issue.id())
                : issue -> new Keyset(issue.createdAt(), issue.id());
        return new ProjectIssuePage(projectKey, Pagination.slice(fetched, limit, keyOf, fingerprint));
    }

    private static <E extends Enum<E>> Set<E> parseAll(List<String> raw, Function<String, E> parser, Class<E> type) {
        EnumSet<E> parsed = EnumSet.noneOf(type);
        if (raw != null) {
            raw.stream().filter(value -> value != null && !value.isBlank()).map(parser).forEach(parsed::add);
        }
        return parsed;
    }
}
