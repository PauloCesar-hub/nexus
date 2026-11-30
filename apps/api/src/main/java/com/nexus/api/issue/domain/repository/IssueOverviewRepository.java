package com.nexus.api.issue.domain.repository;

import com.nexus.api.issue.domain.model.AssignedIssues;
import com.nexus.api.issue.domain.model.IssueGlance;
import com.nexus.api.issue.domain.model.IssueStatus;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Reads over several projects (ADR-069). It checks NO access: {@code projectIds} must come from
 * the caller's visible projects. Trashed issues are never included, and no projects means no rows.
 */
public interface IssueOverviewRepository {

    /** Only statuses that have issues. */
    Map<IssueStatus, Long> countByStatus(Collection<UUID> projectIds);

    /** Open ones (neither DONE nor CANCELLED), most recently updated first. */
    AssignedIssues openAssignedTo(UUID userId, Collection<UUID> projectIds, int limit);

    /** Any status, most recently updated first. */
    List<IssueGlance> recentlyUpdated(Collection<UUID> projectIds, int limit);
}
