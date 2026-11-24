package com.nexus.api.issue.domain.repository;

import com.nexus.api.issue.domain.model.IssueComment;
import com.nexus.api.shared.domain.pagination.Keyset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CommentRepository {

    IssueComment save(IssueComment comment);

    Optional<IssueComment> findById(UUID id);

    /** Keyset page (ADR-012) of an issue's comments, oldest first. */
    List<IssueComment> findPage(UUID issueId, Keyset after, int fetchSize);

    /** Version-conditioned edit (ADR-002). @return false if the version was stale. */
    boolean updateBodyIfVersionMatches(UUID id, String body, long expectedVersion);

    void delete(IssueComment comment);
}
