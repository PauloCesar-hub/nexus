package com.nexus.api.project.domain.repository;

import com.nexus.api.project.domain.model.Project;
import com.nexus.api.project.domain.valueobject.ProjectKey;
import java.util.Optional;
import java.util.UUID;

public interface ProjectRepository {

    Optional<Project> findById(UUID id);

    boolean existsByOrganizationIdAndKey(UUID organizationId, ProjectKey key);

    Project save(Project project);
}
