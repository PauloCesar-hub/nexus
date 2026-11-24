package com.nexus.api.project.infrastructure.persistence;

import com.nexus.api.project.domain.model.ProjectMember;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ProjectMemberJpaRepository extends JpaRepository<ProjectMember, UUID> {

    boolean existsByProjectIdAndUserId(UUID projectId, UUID userId);

    Optional<ProjectMember> findByProjectIdAndUserId(UUID projectId, UUID userId);

    @Query("select m.userId from ProjectMember m where m.projectId = :projectId")
    List<UUID> userIdsOf(@Param("projectId") UUID projectId);
}
