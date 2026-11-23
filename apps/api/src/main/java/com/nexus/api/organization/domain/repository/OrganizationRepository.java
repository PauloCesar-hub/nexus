package com.nexus.api.organization.domain.repository;

import com.nexus.api.organization.domain.model.Organization;
import com.nexus.api.organization.domain.valueobject.Slug;
import com.nexus.api.shared.domain.pagination.Keyset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OrganizationRepository {

    Optional<Organization> findById(UUID id);

    /**
     * SELECT ... FOR UPDATE on the organization row: serialises membership
     * changes of one organization so the "at least one OWNER" invariant
     * cannot be broken by concurrent requests (ADR-013). Requires a transaction.
     */
    Optional<Organization> lockById(UUID id);

    boolean existsBySlug(Slug slug);

    Organization save(Organization organization);

    /** Keyset page (ADR-012) of the organizations {@code userId} is a member of, newest first. */
    List<Organization> findPageForMember(UUID userId, Keyset after, int fetchSize);
}
