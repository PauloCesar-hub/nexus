package com.nexus.api.organization.infrastructure.persistence;

import com.nexus.api.organization.domain.model.OrganizationMember;
import com.nexus.api.organization.domain.repository.OrganizationMemberRepository;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;

@Repository
public class OrganizationMemberRepositoryAdapter implements OrganizationMemberRepository {

    private final OrganizationMemberJpaRepository jpaRepository;

    public OrganizationMemberRepositoryAdapter(OrganizationMemberJpaRepository jpaRepository) {
        this.jpaRepository = jpaRepository;
    }

    @Override
    public boolean hasPermission(UUID organizationId, UUID userId, String permissionCode) {
        return jpaRepository.hasPermission(organizationId, userId, permissionCode);
    }

    @Override
    public boolean existsByOrganizationIdAndUserId(UUID organizationId, UUID userId) {
        return jpaRepository.existsByOrganizationIdAndUserId(organizationId, userId);
    }

    @Override
    public Optional<OrganizationMember> findByOrganizationIdAndUserId(UUID organizationId, UUID userId) {
        return jpaRepository.findByOrganizationIdAndUserId(organizationId, userId);
    }

    @Override
    public OrganizationMember save(OrganizationMember member) {
        return jpaRepository.save(member);
    }
}
