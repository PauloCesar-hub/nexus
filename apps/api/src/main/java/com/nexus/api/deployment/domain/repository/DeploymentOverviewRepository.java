package com.nexus.api.deployment.domain.repository;

import com.nexus.api.deployment.domain.model.DeploymentGlance;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * Reads over several projects (ADR-069). It checks NO access: {@code projectIds} must come from
 * the caller's visible projects. No projects means no rows.
 */
public interface DeploymentOverviewRepository {

    /** Newest first, archived environments excluded. */
    List<DeploymentGlance> latest(Collection<UUID> projectIds, int limit);
}
