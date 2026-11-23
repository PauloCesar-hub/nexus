package com.nexus.api.organization.domain.repository;

import com.nexus.api.organization.domain.model.Organization;
import com.nexus.api.organization.domain.valueobject.Slug;
import java.util.Optional;
import java.util.UUID;

public interface OrganizationRepository {

    Optional<Organization> findById(UUID id);

    boolean existsBySlug(Slug slug);

    Organization save(Organization organization);
}
