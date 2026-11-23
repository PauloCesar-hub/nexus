package com.nexus.api.issue.domain.repository;

import com.nexus.api.issue.domain.model.Issue;
import com.nexus.api.issue.domain.model.IssueStatus;
import com.nexus.api.issue.domain.valueobject.IssueListFilter;
import com.nexus.api.shared.domain.pagination.Keyset;
import com.nexus.api.shared.domain.pagination.TimeSort;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface IssueRepository {

    Optional<Issue> findById(UUID id);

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
}
