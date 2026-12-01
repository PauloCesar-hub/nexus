package com.nexus.api.incident.domain.repository;

import com.nexus.api.incident.domain.model.Incident;
import com.nexus.api.shared.domain.pagination.Keyset;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * Reads over several projects (ADR-069). It checks NO access: {@code projectIds} must come from
 * the caller's visible projects. No projects means no rows.
 */
public interface IncidentOverviewRepository {

    long countUnresolved(Collection<UUID> projectIds);

    /** Keyset page, newest first (ADR-075). {@code organizationId} lets it use its index; it is not an access check. */
    List<Incident> findPage(UUID organizationId, Collection<UUID> projectIds, boolean unresolvedOnly, Keyset after,
                            int fetchSize);

    /** Newest first. */
    List<Incident> newestUnresolved(Collection<UUID> projectIds, int limit);
}
