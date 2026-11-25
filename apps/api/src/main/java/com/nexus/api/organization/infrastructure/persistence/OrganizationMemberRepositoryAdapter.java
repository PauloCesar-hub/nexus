package com.nexus.api.organization.infrastructure.persistence;

import com.nexus.api.organization.domain.model.OrganizationMember;
import com.nexus.api.organization.domain.repository.OrganizationMemberRepository;
import com.nexus.api.shared.domain.pagination.Keyset;
import com.nexus.api.shared.infrastructure.persistence.KeysetJpql;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Repository;

@Repository
public class OrganizationMemberRepositoryAdapter implements OrganizationMemberRepository {

    private final OrganizationMemberJpaRepository jpaRepository;
    private final EntityManager entityManager;

    public OrganizationMemberRepositoryAdapter(OrganizationMemberJpaRepository jpaRepository,
                                               EntityManager entityManager) {
        this.jpaRepository = jpaRepository;
        this.entityManager = entityManager;
    }

    @Override
    public void delete(OrganizationMember member) {
        jpaRepository.delete(member);
        jpaRepository.flush();
    }

    @Override
    public boolean hasOtherActiveMemberWithRole(UUID organizationId, UUID roleId, UUID excludedUserId) {
        return jpaRepository.hasOtherActiveMemberWithRole(organizationId, roleId, excludedUserId);
    }

    @Override
    public List<OrganizationMember> findPage(UUID organizationId, Keyset after, int fetchSize) {
        String jpql = "select m from OrganizationMember m where m.organizationId = :organizationId"
                + KeysetJpql.after("m", "createdAt", false, after)
                + KeysetJpql.orderBy("m", "createdAt", false);   // idx_org_members_org_created (V5)
        TypedQuery<OrganizationMember> query = entityManager.createQuery(jpql, OrganizationMember.class)
                .setParameter("organizationId", organizationId);
        return KeysetJpql.bind(query, after, fetchSize).getResultList();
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
    public boolean lockMembershipForAuthorization(UUID organizationId, UUID userId) {
        return jpaRepository.lockMembershipForAuthorization(organizationId, userId).isPresent();
    }

    @Override
    public Optional<UUID> lockMembershipId(UUID organizationId, UUID userId) {
        return jpaRepository.lockMembershipId(organizationId, userId);
    }

    @Override
    public Optional<OrganizationMember> findByOrganizationIdAndUserId(UUID organizationId, UUID userId) {
        return jpaRepository.findByOrganizationIdAndUserId(organizationId, userId);
    }

    @Override
    public OrganizationMember save(OrganizationMember member) {
        return jpaRepository.save(member);
    }

    @Override
    public List<UUID> findOrganizationIdsByUserAndRole(UUID userId, UUID roleId) {
        return jpaRepository.findOrganizationIdsByUserAndRole(userId, roleId);
    }

    @Override
    public Optional<Set<String>> permissionsOfMember(UUID organizationId, UUID userId) {
        @SuppressWarnings("unchecked")
        List<Object[]> rows = entityManager.createNativeQuery("""
                SELECT m.id, p.code
                FROM organization_members m
                LEFT JOIN role_permissions rp ON rp.role_id = m.role_id
                LEFT JOIN permissions p ON p.id = rp.permission_id
                WHERE m.organization_id = :organizationId AND m.user_id = :userId
                """)
                .setParameter("organizationId", organizationId)
                .setParameter("userId", userId)
                .getResultList();
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        Set<String> codes = new HashSet<>();
        for (Object[] row : rows) {
            if (row[1] != null) {
                codes.add((String) row[1]);
            }
        }
        return Optional.of(Set.copyOf(codes));
    }
}
