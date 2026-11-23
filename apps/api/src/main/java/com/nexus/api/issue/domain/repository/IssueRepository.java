package com.nexus.api.issue.domain.repository;

import com.nexus.api.issue.domain.model.Issue;
import com.nexus.api.issue.domain.model.IssueStatus;
import java.util.Optional;
import java.util.UUID;

public interface IssueRepository {

    Optional<Issue> findById(UUID id);

    Issue save(Issue issue);

    /**
     * Updates {@code status} only if the row's current version equals
     * {@code expectedVersion}, incrementing version in the same statement.
     *
     * @return true if exactly one row was updated, false if the expected
     *         version was stale (someone else changed the row first)
     */
    boolean updateStatusIfVersionMatches(UUID id, IssueStatus newStatus, long expectedVersion);
}
