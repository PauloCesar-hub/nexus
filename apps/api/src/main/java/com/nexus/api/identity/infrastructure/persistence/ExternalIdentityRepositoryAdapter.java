package com.nexus.api.identity.infrastructure.persistence;

import com.nexus.api.identity.application.service.ExternalIdentityAlreadyLinkedException;
import com.nexus.api.identity.domain.model.ExternalIdentity;
import com.nexus.api.identity.domain.repository.ExternalIdentityRepository;
import com.nexus.api.shared.infrastructure.persistence.UniqueConstraints;
import java.util.Optional;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Repository;

@Repository
public class ExternalIdentityRepositoryAdapter implements ExternalIdentityRepository {

    private final ExternalIdentityJpaRepository jpaRepository;

    public ExternalIdentityRepositoryAdapter(ExternalIdentityJpaRepository jpaRepository) {
        this.jpaRepository = jpaRepository;
    }

    @Override
    public Optional<ExternalIdentity> findByIssuerAndSubject(String issuer, String subject) {
        return jpaRepository.findByIssuerAndSubject(issuer, subject);
    }

    /** saveAndFlush so a concurrent first sign-in surfaces HERE, as the domain exception (ROADMAP 1.3). */
    @Override
    public ExternalIdentity save(ExternalIdentity identity) {
        try {
            return jpaRepository.saveAndFlush(identity);
        } catch (DataIntegrityViolationException ex) {
            if (UniqueConstraints.isViolationOf(ex, "uq_external_identities_issuer_subject")) {
                throw new ExternalIdentityAlreadyLinkedException();
            }
            throw ex;
        }
    }
}
