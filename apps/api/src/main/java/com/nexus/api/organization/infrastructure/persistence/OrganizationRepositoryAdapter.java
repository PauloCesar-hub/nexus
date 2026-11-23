package com.nexus.api.organization.infrastructure.persistence;

import com.nexus.api.organization.application.service.SlugAlreadyInUseException;
import com.nexus.api.organization.domain.model.Organization;
import com.nexus.api.organization.domain.repository.OrganizationRepository;
import com.nexus.api.organization.domain.valueobject.Slug;
import com.nexus.api.shared.domain.pagination.Keyset;
import com.nexus.api.shared.infrastructure.persistence.KeysetJpql;
import com.nexus.api.shared.infrastructure.persistence.UniqueConstraints;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Repository;

@Repository
public class OrganizationRepositoryAdapter implements OrganizationRepository {

    private final OrganizationJpaRepository jpaRepository;
    private final EntityManager entityManager;

    public OrganizationRepositoryAdapter(OrganizationJpaRepository jpaRepository, EntityManager entityManager) {
        this.jpaRepository = jpaRepository;
        this.entityManager = entityManager;
    }

    @Override
    public List<Organization> findPageForMember(UUID userId, Keyset after, int fetchSize) {
        // Membership via idx_org_members_user; a user belongs to few organizations,
        // so ordering that small set needs no extra index (ADR-012).
        String jpql = "select o from Organization o where exists ("
                + "select m.id from OrganizationMember m where m.organizationId = o.id and m.userId = :userId)"
                + KeysetJpql.after("o", "createdAt", true, after)
                + KeysetJpql.orderBy("o", "createdAt", true);
        TypedQuery<Organization> query = entityManager.createQuery(jpql, Organization.class)
                .setParameter("userId", userId);
        return KeysetJpql.bind(query, after, fetchSize).getResultList();
    }

    @Override
    public Optional<Organization> findById(UUID id) {
        return jpaRepository.findById(id);
    }

    @Override
    public Optional<Organization> lockById(UUID id) {
        return jpaRepository.lockById(id);
    }

    @Override
    public boolean existsBySlug(Slug slug) {
        return jpaRepository.existsBySlug(slug);
    }

    /**
     * Flushes so a concurrent duplicate surfaces HERE, as the same exception
     * the service's pre-check throws (409), not at commit as a 500.
     * See {@link UniqueConstraints}.
     */
    @Override
    public Organization save(Organization organization) {
        try {
            return jpaRepository.saveAndFlush(organization);
        } catch (DataIntegrityViolationException ex) {
            if (UniqueConstraints.isViolationOf(ex, "uq_organizations_slug")) {
                throw new SlugAlreadyInUseException(organization.slug().value());
            }
            throw ex;
        }
    }
}
