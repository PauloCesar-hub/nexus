package com.nexus.api.organization.application.service;

import com.nexus.api.organization.domain.model.Organization;
import com.nexus.api.organization.domain.repository.OrganizationMemberRepository;
import com.nexus.api.organization.domain.repository.OrganizationRepository;
import com.nexus.api.shared.security.TenantContext;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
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

        TenantContext.enter(organizationId);   // access granted: this request operates in this tenant (ADR-022)
        return organization;
    }

    /**
     * Membership first, then permission (ADR-013): a non-member gets the same
     * 404 as for a nonexistent organization; a member whose role lacks the
     * permission gets a 403 - they can already see the organization.
     *
     * @throws OrganizationAccessDeniedException     not a member / no such organization (404)
     * @throws OrganizationPermissionDeniedException member without the permission (403)
     */
    @Transactional(readOnly = true)
    public Organization requirePermission(UUID organizationId, UUID requestingUserId,
                                          OrganizationPermission permission) {
        Organization organization = getForMember(organizationId, requestingUserId);
        if (!organizationMemberRepository.hasPermission(organizationId, requestingUserId, permission.code())) {
            throw new OrganizationPermissionDeniedException(permission);
        }
        return organization;
    }

    /**
     * Non-throwing permission check for callers that branch on it (e.g. "may
     * this member see private projects?"). False for non-members.
     */
    @Transactional(readOnly = true)
    public boolean hasPermission(UUID organizationId, UUID userId, OrganizationPermission permission) {
        return granted(organizationId,
                organizationMemberRepository.hasPermission(organizationId, userId, permission.code()));
    }

    @Transactional(readOnly = true)
    public boolean isMember(UUID organizationId, UUID userId) {
        return granted(organizationId, organizationMemberRepository.existsByOrganizationIdAndUserId(organizationId, userId));
    }

    /** Locks the membership generation against removal until the project grant commits. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<UUID> lockMembershipId(UUID organizationId, UUID userId) {
        return organizationMemberRepository.lockMembershipId(organizationId, userId);
    }

    /**
     * Every POSITIVE answer means the request is operating on this organization's
     * data (whether the user asked about is the caller or, e.g., an assignee being
     * validated - always inside the same organization). A negative answer records
     * nothing: denied requests have no tenant (ADR-022).
     */
    private static boolean granted(UUID organizationId, boolean answer) {
        if (answer) {
            TenantContext.enter(organizationId);
        }
        return answer;
    }
}
