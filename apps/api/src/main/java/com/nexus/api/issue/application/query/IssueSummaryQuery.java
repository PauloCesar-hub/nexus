package com.nexus.api.issue.application.query;

import com.nexus.api.issue.domain.model.Issue;
import com.nexus.api.issue.domain.model.IssuePriority;
import com.nexus.api.issue.domain.model.IssueStatus;
import com.nexus.api.issue.domain.repository.IssueRepository;
import com.nexus.api.issue.domain.valueobject.IssueListFilter;
import com.nexus.api.project.application.service.ProjectAccessService;
import com.nexus.api.project.application.service.ProjectRef;
import com.nexus.api.shared.domain.pagination.TimeSort;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Issues for read-only consumers acting for a caller (the assistant, ADR-050). Same
 * visibility as the REST API (project visibility, trash excluded), checked with booleans:
 * a refusal is {@code empty()}, identical for "not visible" and "does not exist".
 */
@Service
public class IssueSummaryQuery {

    public static final int MAX_DESCRIPTION = 1_000;
    public static final int MAX_LIMIT = 20;
    public static final int MAX_TEXT = IssueListFilter.MAX_TEXT;
    /** Valid filter values, as plain strings for callers that may not see the domain enums (R6). */
    public static final List<String> STATUSES = Arrays.stream(IssueStatus.values()).map(Enum::name).toList();
    public static final List<String> PRIORITIES = Arrays.stream(IssuePriority.values()).map(Enum::name).toList();

    private final ProjectAccessService access;
    private final IssueRepository issues;

    public IssueSummaryQuery(ProjectAccessService access, IssueRepository issues) {
        this.access = access;
        this.issues = issues;
    }

    /** An issue of THIS project by number; another project's issue is simply not found here. */
    @Transactional(readOnly = true)
    public Optional<IssueSummary> byNumber(UUID projectId, UUID callerId, int number) {
        Optional<ProjectRef> project = access.visibleRef(projectId, callerId);
        if (project.isEmpty()) {
            return Optional.empty();
        }
        return issues.findByProjectIdAndNumber(projectId, number)
                .filter(i -> !i.isDeleted())
                .map(i -> summary(i, project.get().key()));
    }

    /**
     * Most recently updated first. {@code statuses}/{@code priorities} must be names from
     * {@link #STATUSES}/{@link #PRIORITIES} (empty = any); the caller validates them.
     * {@code text} (null = any) is full-text search over title and description (ADR-053),
     * at most {@link IssueListFilter#MAX_TEXT} characters - the caller checks the length.
     */
    @Transactional(readOnly = true)
    public Optional<List<IssueSummary>> search(UUID projectId, UUID callerId, Set<String> statuses,
                                               Set<String> priorities, String text, int limit) {
        Optional<ProjectRef> project = access.visibleRef(projectId, callerId);
        if (project.isEmpty()) {
            return Optional.empty();
        }
        Set<IssueStatus> s = EnumSet.noneOf(IssueStatus.class);
        statuses.forEach(name -> s.add(IssueStatus.valueOf(name)));
        Set<IssuePriority> p = EnumSet.noneOf(IssuePriority.class);
        priorities.forEach(name -> p.add(IssuePriority.valueOf(name)));
        int bounded = Math.clamp(limit, 1, MAX_LIMIT);
        String key = project.get().key();
        return Optional.of(issues.findPage(new IssueListFilter(projectId, s, p, null, text), TimeSort.UPDATED_AT_DESC,
                        null, bounded).stream()
                .map(i -> summary(i, key))
                .toList());
    }

    /**
     * The issues with these ids that the caller can see IN THIS PROJECT, in the order given
     * (ADR-054: retrieval hits are re-read here, never trusted from the index). Trashed
     * issues and issues of any other project are silently left out; at most
     * {@link #MAX_LIMIT} ids are read.
     */
    @Transactional(readOnly = true)
    public Optional<Map<UUID, IssueSummary>> byIds(UUID projectId, UUID callerId, List<UUID> ids) {
        Optional<ProjectRef> project = access.visibleRef(projectId, callerId);
        if (project.isEmpty()) {
            return Optional.empty();
        }
        List<UUID> bounded = ids.stream().distinct().limit(MAX_LIMIT).toList();
        Map<UUID, Issue> found = new HashMap<>();
        for (Issue i : issues.findAllByIds(bounded)) {
            if (!i.isDeleted() && i.projectId().equals(projectId)) {
                found.put(i.id(), i);
            }
        }
        String key = project.get().key();
        Map<UUID, IssueSummary> ordered = new LinkedHashMap<>();
        for (UUID id : bounded) {
            Issue i = found.get(id);
            if (i != null) {
                ordered.put(id, summary(i, key));
            }
        }
        return Optional.of(ordered);
    }

    private static IssueSummary summary(Issue i, String projectKey) {
        String description = i.description();
        if (description != null && description.length() > MAX_DESCRIPTION) {
            description = description.substring(0, MAX_DESCRIPTION);
        }
        return new IssueSummary(projectKey + "-" + i.number(), i.title(), description, i.status().name(),
                i.priority().name(), i.assigneeId(), i.creatorId(), i.createdAt(), i.updatedAt());
    }
}
