package com.nexus.api.organization.application.service;

import com.nexus.api.organization.domain.model.Organization;
import com.nexus.api.organization.domain.repository.OrganizationMemberRepository;
import com.nexus.api.organization.domain.repository.OrganizationRepository;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Resolves "can this caller see this organization" - the Tenant step of the
 * pipeline in project brief section 10
 * (Authentication → Identity → Tenant → Authorization → Resource).
 *
 * <p>This is intentionally a membership check only ("are you in this org at
 * all"), not a permission check ("can you specifically read/write this").
 * Per-permission authorization (the {@code roles} ↔ {@code permissions}
 * join) has no enforcement code anywhere yet - see {@code V2__seed_roles.sql}.
 *
 * <p>When Project/Issue exist, their own access checks should look like
 * this one - resolve the resource, then confirm the caller is a member of
 * ITS organization, not just any organization. Don't skip straight to
 * "does a valid JWT exist" and assume that's enough; a valid token proves
 * identity, not tenant membership.
 */
@Service
public class OrganizationAccessService {

    private final OrganizationRepository organizationRepository;
    private final OrganizationMemberRepository organizationMemberRepository;

    public OrganizationAccessService(
            OrganizationRepository organizationRepository,
            OrganizationMemberRepository organizationMemberRepository) {
        this.organizationRepository = organizationRepository;
        this.organizationMemberRepository = organizationMemberRepository;
    }

    /**
     * @throws OrganizationAccessDeniedException if the organization doesn't
     *         exist, or exists but {@code requestingUserId} isn't a member -
     *         both cases produce the exact same exception on purpose.
     */
    @Transactional(readOnly = true)
    public Organization getForMember(UUID organizationId, UUID requestingUserId) {
        Organization organization = organizationRepository
                .findById(organizationId)
                .orElseThrow(OrganizationAccessDeniedException::new);

        if (!organizationMemberRepository.existsByOrganizationIdAndUserId(organizationId, requestingUserId)) {
            throw new OrganizationAccessDeniedException();
        }

        return organization;
    }
}
