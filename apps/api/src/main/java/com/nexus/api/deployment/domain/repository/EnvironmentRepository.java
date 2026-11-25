package com.nexus.api.deployment.domain.repository;

import com.nexus.api.deployment.domain.model.Environment;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface EnvironmentRepository {

    /**
     * Inserts or updates and flushes.
     *
     * @throws com.nexus.api.deployment.application.service.EnvironmentNameTakenException on uq_environments_project_name
     * @throws com.nexus.api.deployment.application.service.EnvironmentVersionConflictException if a concurrent update won
     */
    Environment save(Environment environment);

    Optional<Environment> findById(UUID id);

    /** Ordered by name. Bounded: at most {@code MAX_PER_PROJECT} rows (ADR-038). */
    List<Environment> findByProject(UUID projectId, boolean includeArchived);

    /** Archived ones included: they keep their name and their slot. */
    long countByProject(UUID projectId);
}
