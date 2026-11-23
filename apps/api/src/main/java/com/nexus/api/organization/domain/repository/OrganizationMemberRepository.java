package com.nexus.api.organization.domain.repository;

import com.nexus.api.organization.domain.model.OrganizationMember;
import java.util.Optional;
import java.util.UUID;

public interface OrganizationMemberRepository {

    boolean existsByOrganizationIdAndUserId(UUID organizationId, UUID userId);

    Optional<OrganizationMember> findByOrganizationIdAndUserId(UUID organizationId, UUID userId);

    OrganizationMember save(OrganizationMember member);

    /**
     * True if the user is a member of the organization AND their role grants
     * the permission {@code permissionCode} (a row of the permissions table).
     * Takes the code, not the application-layer enum: the domain must not
     * depend on the application layer (architecture rule R2).
     */
    boolean hasPermission(UUID organizationId, UUID userId, String permissionCode);
}
