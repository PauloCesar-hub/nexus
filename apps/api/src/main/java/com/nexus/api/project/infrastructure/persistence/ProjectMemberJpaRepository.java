package com.nexus.api.project.infrastructure.persistence;

import com.nexus.api.project.domain.model.ProjectMember;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ProjectMemberJpaRepository extends JpaRepository<ProjectMember, UUID> {

    boolean existsByProjectIdAndUserId(UUID projectId, UUID userId);

    Optional<ProjectMember> findByProjectIdAndUserId(UUID projectId, UUID userId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(nativeQuery = true, value = """
            DELETE FROM project_members pm
            USING projects p
            WHERE pm.project_id = p.id AND p.organization_id = :organizationId AND pm.user_id = :userId
              AND pm.created_at <= :before
            """)
    int deleteAllForUserInOrganization(@Param("organizationId") UUID organizationId, @Param("userId") UUID userId,
                                       @Param("before") java.time.Instant before);
}
