package com.nexus.api.issue.infrastructure.persistence;

import com.nexus.api.issue.domain.model.Issue;
import com.nexus.api.issue.domain.model.IssuePriority;
import com.nexus.api.issue.domain.model.IssueStatus;
import com.nexus.api.shared.infrastructure.persistence.SystemBulkUpdate;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface IssueJpaRepository extends JpaRepository<Issue, UUID> {

    Optional<Issue> findByProjectIdAndNumber(UUID projectId, int number);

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

    /** Title/description/priority in one version-conditioned statement (ADR-002). */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Issue i SET i.title = :title, i.description = :description, i.priority = :priority, "
            + "i.updatedAt = :now, i.version = i.version + 1 WHERE i.id = :id AND i.version = :expectedVersion")
    int updateDetailsIfVersionMatches(
            @Param("id") UUID id,
            @Param("title") String title,
            @Param("description") String description,
            @Param("priority") IssuePriority priority,
            @Param("expectedVersion") long expectedVersion,
            @Param("now") Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Issue i SET i.assigneeId = :assigneeId, i.updatedAt = :now, i.version = i.version + 1 "
            + "WHERE i.id = :id AND i.version = :expectedVersion")
    int updateAssigneeIfVersionMatches(
            @Param("id") UUID id,
            @Param("assigneeId") UUID assigneeId,
            @Param("expectedVersion") long expectedVersion,
            @Param("now") Instant now);

    @SystemBulkUpdate(reason = "Assignee lost access to the project (ADR-015): no client version exists; the "
            + "version is still bumped so concurrent editors get a conflict instead of overwriting.")
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Issue i SET i.assigneeId = null, i.updatedAt = :now, i.version = i.version + 1 "
            + "WHERE i.projectId = :projectId AND i.assigneeId = :userId")
    int unassignUserInProject(@Param("projectId") UUID projectId, @Param("userId") UUID userId,
                              @Param("now") Instant now);

    @Query("SELECT DISTINCT i.projectId FROM Issue i WHERE i.assigneeId = :userId")
    List<UUID> projectIdsWithIssuesAssignedTo(@Param("userId") UUID userId);

    @Query("SELECT DISTINCT i.assigneeId FROM Issue i WHERE i.projectId = :projectId AND i.assigneeId IS NOT NULL")
    List<UUID> assigneesInProject(@Param("projectId") UUID projectId);

    /** Move to trash, version-conditioned (ADR-002/017): never trashes an issue someone just changed. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Issue i SET i.deletedAt = :now, i.deletedBy = :by, i.updatedAt = :now, i.version = i.version + 1 "
            + "WHERE i.id = :id AND i.version = :expectedVersion AND i.deletedAt IS NULL")
    int trashIfVersionMatches(@Param("id") UUID id, @Param("by") UUID by,
                              @Param("expectedVersion") long expectedVersion, @Param("now") Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Issue i SET i.deletedAt = null, i.deletedBy = null, i.updatedAt = :now, i.version = i.version + 1 "
            + "WHERE i.id = :id AND i.version = :expectedVersion AND i.deletedAt IS NOT NULL")
    int restoreIfVersionMatches(@Param("id") UUID id, @Param("expectedVersion") long expectedVersion,
                                @Param("now") Instant now);
}
