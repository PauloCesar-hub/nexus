package com.nexus.api.organization.infrastructure.persistence;

import com.nexus.api.organization.application.service.SlugAlreadyInUseException;
import com.nexus.api.organization.domain.model.Organization;
import com.nexus.api.organization.domain.repository.OrganizationRepository;
import com.nexus.api.organization.domain.valueobject.Slug;
import com.nexus.api.shared.infrastructure.persistence.UniqueConstraints;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Repository;

@Repository
public class OrganizationRepositoryAdapter implements OrganizationRepository {

    private final OrganizationJpaRepository jpaRepository;

    public OrganizationRepositoryAdapter(OrganizationJpaRepository jpaRepository) {
        this.jpaRepository = jpaRepository;
    }

    @Override
    public Optional<Organization> findById(UUID id) {
        return jpaRepository.findById(id);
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
