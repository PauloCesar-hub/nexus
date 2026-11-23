package com.nexus.api.issue.infrastructure.persistence;

import com.nexus.api.issue.domain.model.Issue;
import com.nexus.api.issue.domain.model.IssueStatus;
import java.time.Instant;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface IssueJpaRepository extends JpaRepository<Issue, UUID> {

    /**
     * A bulk UPDATE whose {@code AND i.version = :expectedVersion} predicate
     * IS the optimistic lock (see {@code ChangeIssueStatusService}).
     *
     * <p>Bulk updates bypass the first-level cache. The service has already
     * loaded this Issue in the same transaction (tenant check), so without
     * {@code clearAutomatically} a refetch after a FAILED update would
     * return that stale copy and put the wrong {@code currentVersion} in the
     * 409 body. {@code flushAutomatically} writes pending changes first.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Issue i SET i.status = :status, i.updatedAt = :now, i.version = i.version + 1 "
            + "WHERE i.id = :id AND i.version = :expectedVersion")
    int updateStatusIfVersionMatches(
            @Param("id") UUID id,
            @Param("status") IssueStatus status,
            @Param("expectedVersion") long expectedVersion,
            @Param("now") Instant now);
}
