package com.nexus.api.organization.domain.repository;

import com.nexus.api.organization.domain.model.OrganizationMember;
import com.nexus.api.shared.domain.pagination.Keyset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public interface OrganizationMemberRepository {

    boolean existsByOrganizationIdAndUserId(UUID organizationId, UUID userId);

    boolean lockMembershipForAuthorization(UUID organizationId, UUID userId);

    Optional<UUID> lockMembershipId(UUID organizationId, UUID userId);

    Optional<OrganizationMember> findByOrganizationIdAndUserId(UUID organizationId, UUID userId);

    OrganizationMember save(OrganizationMember member);

    void delete(OrganizationMember member);

    boolean hasOtherActiveMemberWithRole(UUID organizationId, UUID roleId, UUID excludedUserId);

    /** Keyset page (ADR-012) of an organization's members, oldest first. */
    List<OrganizationMember> findPage(UUID organizationId, Keyset after, int fetchSize);

    /**
     * True if the user is a member of the organization AND their role grants
     * the permission {@code permissionCode} (a row of the permissions table).
     * Takes the code, not the application-layer enum: the domain must not
     * depend on the application layer (architecture rule R2).
     */
    boolean hasPermission(UUID organizationId, UUID userId, String permissionCode);

    /** Ids of the organizations where the user holds that role, ordered by id (stable lock order). */
    List<UUID> findOrganizationIdsByUserAndRole(UUID userId, UUID roleId);

    /**
     * Membership and its permission codes in ONE query (ADR-034): empty = not a
     * member; present (possibly an empty set) = member with those permissions.
     */
    Optional<Set<String>> permissionsOfMember(UUID organizationId, UUID userId);
}
