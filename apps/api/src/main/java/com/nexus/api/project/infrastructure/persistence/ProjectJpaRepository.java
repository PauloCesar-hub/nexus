package com.nexus.api.project.infrastructure.persistence;

import com.nexus.api.project.domain.model.Project;
import com.nexus.api.project.domain.valueobject.ProjectKey;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ProjectJpaRepository extends JpaRepository<Project, UUID> {

    @Query(value = "SELECT id FROM projects WHERE id = :id AND archived_at IS NULL FOR NO KEY UPDATE", nativeQuery = true)
    Optional<UUID> lockActive(@Param("id") UUID id);

    boolean existsByOrganizationIdAndKey(UUID organizationId, ProjectKey key);

    Optional<Project> findByOrganizationIdAndKey(UUID organizationId, ProjectKey key);
}
