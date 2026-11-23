package com.nexus.api.organization.domain.repository;

import com.nexus.api.organization.domain.model.OrganizationMember;
import java.util.Optional;
import java.util.UUID;

public interface OrganizationMemberRepository {

    boolean existsByOrganizationIdAndUserId(UUID organizationId, UUID userId);

    Optional<OrganizationMember> findByOrganizationIdAndUserId(UUID organizationId, UUID userId);

    OrganizationMember save(OrganizationMember member);
}
