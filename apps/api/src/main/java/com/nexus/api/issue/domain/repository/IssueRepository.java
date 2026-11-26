package com.nexus.api.issue.domain.repository;

import com.nexus.api.issue.domain.model.Issue;
import com.nexus.api.issue.domain.model.IssuePriority;
import com.nexus.api.issue.domain.model.IssueStatus;
import com.nexus.api.issue.domain.valueobject.IssueListFilter;
import com.nexus.api.shared.domain.pagination.Keyset;
import com.nexus.api.shared.domain.pagination.TimeSort;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface IssueRepository {

    Optional<Issue> findById(UUID id);

    Optional<Issue> findByProjectIdAndNumber(UUID projectId, int number);

    Issue save(Issue issue);

    /**
     * One keyset page (ADR-012): issues matching {@code filter}, ordered by
     * {@code sort} then id, strictly after {@code after} (null = first page).
     * Callers fetch {@code limit + 1} to learn whether a next page exists.
     */
    List<Issue> findPage(IssueListFilter filter, TimeSort sort, Keyset after, int fetchSize);

    /**
     * Updates {@code status} only if the row's current version equals
     * {@code expectedVersion}, incrementing version in the same statement.
     *
     * @return true if exactly one row was updated, false if the expected
     *         version was stale (someone else changed the row first)
     */
    boolean updateStatusIfVersionMatches(UUID id, IssueStatus newStatus, long expectedVersion);

    /** Version-conditioned (ADR-002). @return false if the version was stale. */
    boolean updateDetailsIfVersionMatches(UUID id, String title, String description, IssuePriority priority,
                                          long expectedVersion);

    /** Version-conditioned (ADR-002). {@code assigneeId} null = unassign. @return false if stale. */
    boolean updateAssigneeIfVersionMatches(UUID id, UUID assigneeId, long expectedVersion);

    /** System operation (ADR-015): bumps version, no client version. @return issues changed. */
    int unassignUserInProject(UUID projectId, UUID userId);

    List<UUID> projectIdsWithIssuesAssignedTo(UUID userId);

    List<UUID> assigneesInProject(UUID projectId);

    /** Version-conditioned trash (ADR-017). @return false if stale or already in the trash. */
    boolean trashIfVersionMatches(UUID id, UUID by, long expectedVersion);

    /** Version-conditioned restore. @return false if stale or not in the trash. */
    boolean restoreIfVersionMatches(UUID id, long expectedVersion);

    /** Keyset page of a project's trashed issues, most recently deleted first. */
    List<Issue> findTrashPage(UUID projectId, Keyset after, int fetchSize);

    /** The issues with these ids, trashed included, in no particular order (callers filter and order). */
    List<Issue> findAllByIds(java.util.Collection<UUID> ids);

    /**
     * Keyset over ALL projects by id: issues not in the trash with an id after {@code after}
     * (null = from the start). System scans only (the retrieval backfill, ADR-054).
     */
    List<Issue> findActiveAfter(UUID after, int limit);
}
