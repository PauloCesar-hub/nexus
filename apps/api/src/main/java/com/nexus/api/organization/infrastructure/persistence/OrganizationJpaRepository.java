package com.nexus.api.organization.infrastructure.persistence;

import com.nexus.api.organization.domain.model.Organization;
import com.nexus.api.organization.domain.valueobject.Slug;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OrganizationJpaRepository extends JpaRepository<Organization, UUID> {

    boolean existsBySlug(Slug slug);
}
