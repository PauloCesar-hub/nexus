package com.nexus.api.organization.infrastructure.persistence;

import com.nexus.api.organization.domain.model.OrganizationMember;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OrganizationMemberJpaRepository extends JpaRepository<OrganizationMember, UUID> {

    boolean existsByOrganizationIdAndUserId(UUID organizationId, UUID userId);

    @Query(nativeQuery = true, value = """
            SELECT id FROM organization_members
            WHERE organization_id = :organizationId AND user_id = :userId
            FOR KEY SHARE
            """)
    Optional<UUID> lockMembershipId(@Param("organizationId") UUID organizationId, @Param("userId") UUID userId);

    @Query(nativeQuery = true, value = """
            SELECT id FROM organization_members
            WHERE organization_id = :organizationId AND user_id = :userId
            FOR SHARE
            """)
    Optional<UUID> lockMembershipForAuthorization(@Param("organizationId") UUID organizationId,
                                                  @Param("userId") UUID userId);

    Optional<OrganizationMember> findByOrganizationIdAndUserId(UUID organizationId, UUID userId);

    @Query(nativeQuery = true, value = """
            SELECT EXISTS (
                SELECT 1 FROM organization_members m JOIN users u ON u.id = m.user_id
                WHERE m.organization_id = :organizationId AND m.role_id = :roleId
                  AND m.user_id <> :excludedUserId AND u.is_active)
            """)
    boolean hasOtherActiveMemberWithRole(@Param("organizationId") UUID organizationId, @Param("roleId") UUID roleId,
                                         @Param("excludedUserId") UUID excludedUserId);

    /** One round trip: member -> role -> permission (ADR-013). Uses uq_org_members_org_user + PKs. */
    @Query(nativeQuery = true, value = """
            SELECT EXISTS (
                SELECT 1
                FROM organization_members m
                JOIN role_permissions rp ON rp.role_id = m.role_id
                JOIN permissions p ON p.id = rp.permission_id
                WHERE m.organization_id = :organizationId AND m.user_id = :userId AND p.code = :code)
            """)
    boolean hasPermission(@Param("organizationId") UUID organizationId, @Param("userId") UUID userId,
                          @Param("code") String code);

    @Query("select m.organizationId from OrganizationMember m where m.userId = :userId and m.roleId = :roleId "
            + "order by m.organizationId")
    List<UUID> findOrganizationIdsByUserAndRole(@Param("userId") UUID userId, @Param("roleId") UUID roleId);
}
