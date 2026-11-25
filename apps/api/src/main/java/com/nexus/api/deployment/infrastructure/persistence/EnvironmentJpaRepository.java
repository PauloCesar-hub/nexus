package com.nexus.api.deployment.infrastructure.persistence;

import com.nexus.api.deployment.domain.model.Environment;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface EnvironmentJpaRepository extends JpaRepository<Environment, UUID> {

    @Query("select e from Environment e where e.projectId = :projectId "
            + "and (:includeArchived = true or e.archivedAt is null) order by e.name")
    List<Environment> findByProject(@Param("projectId") UUID projectId,
                                    @Param("includeArchived") boolean includeArchived);

    long countByProjectId(UUID projectId);
}
