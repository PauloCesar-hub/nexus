package com.nexus.api.project.infrastructure.persistence;

import com.nexus.api.project.domain.model.Project;
import com.nexus.api.project.domain.valueobject.ProjectKey;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ProjectJpaRepository extends JpaRepository<Project, UUID> {

    boolean existsByOrganizationIdAndKey(UUID organizationId, ProjectKey key);

    Optional<Project> findByOrganizationIdAndKey(UUID organizationId, ProjectKey key);
}
