package com.nexus.api.identity.domain.repository;

import com.nexus.api.identity.domain.model.ExternalIdentity;
import java.util.Optional;

public interface ExternalIdentityRepository {

    Optional<ExternalIdentity> findByIssuerAndSubject(String issuer, String subject);

    /** @throws com.nexus.api.identity.application.service.ExternalIdentityAlreadyLinkedException on a concurrent link */
    ExternalIdentity save(ExternalIdentity identity);
}
