package com.nexus.api.project.domain.repository;

import com.nexus.api.project.domain.model.Project;
import com.nexus.api.project.domain.valueobject.ProjectKey;
import com.nexus.api.shared.domain.pagination.Keyset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ProjectRepository {

    Optional<Project> findById(UUID id);

    boolean existsByOrganizationIdAndKey(UUID organizationId, ProjectKey key);

    Project save(Project project);

    /** Keyset page (ADR-012) of an organization's projects, newest first. */
    List<Project> findPageByOrganization(UUID organizationId, Keyset after, int fetchSize);
}
