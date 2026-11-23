package com.nexus.api.organization.application.query;

import com.nexus.api.organization.domain.model.Organization;
import com.nexus.api.organization.domain.repository.OrganizationRepository;
import com.nexus.api.shared.application.pagination.Pagination;
import com.nexus.api.shared.application.pagination.Slice;
import com.nexus.api.shared.domain.pagination.Keyset;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** {@code GET /organizations}: the caller's organizations, newest first (ROADMAP 2.1, ADR-012). */
@Service
public class ListMyOrganizationsQuery {

    private final OrganizationRepository organizationRepository;

    public ListMyOrganizationsQuery(OrganizationRepository organizationRepository) {
        this.organizationRepository = organizationRepository;
    }

    @Transactional(readOnly = true)
    public Slice<Organization> list(UUID callerId, Integer requestedLimit, String cursor) {
        int limit = Pagination.limit(requestedLimit);
        String fingerprint = Pagination.fingerprint("my-organizations", callerId);
        Keyset after = Pagination.decode(cursor, fingerprint);
        return Pagination.slice(organizationRepository.findPageForMember(callerId, after, limit + 1), limit,
                org -> new Keyset(org.createdAt(), org.id()), fingerprint);
    }
}
