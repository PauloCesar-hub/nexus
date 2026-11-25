package com.nexus.api.organization.application.service;

import com.nexus.api.organization.domain.model.Organization;
import com.nexus.api.organization.domain.repository.OrganizationMemberRepository;
import com.nexus.api.organization.domain.repository.OrganizationRepository;
import com.nexus.api.shared.application.cache.CacheAside;
import com.nexus.api.shared.application.cache.Caches;
import com.nexus.api.shared.application.ratelimit.TenantRateLimit;
import com.nexus.api.shared.security.TenantContext;
import java.time.Duration;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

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
    private final CacheAside<MemberKey, Set<String>> memberships;
    private final TenantRateLimit tenantRateLimit;

    public OrganizationAccessService(
            OrganizationRepository organizationRepository,
            OrganizationMemberRepository organizationMemberRepository,
            Caches caches,
            TenantRateLimit tenantRateLimit) {
        this.tenantRateLimit = tenantRateLimit;
        this.organizationRepository = organizationRepository;
        this.organizationMemberRepository = organizationMemberRepository;
        // ADR-034: short TTL as the ceiling if an invalidation is lost; "not a member" for 2 s.
        this.memberships = caches.create("org-membership", Duration.ofSeconds(10), Duration.ofSeconds(2), 100_000,
                MemberKey::parse);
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

        if (membership(organizationId, requestingUserId).isEmpty()) {
            throw new OrganizationAccessDeniedException();
        }

        enterTenant(organizationId);   // access granted: this request operates in this tenant (ADR-022)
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
        if (!membership(organizationId, requestingUserId).orElse(Set.of()).contains(permission.code())) {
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
                membership(organizationId, userId).map(codes -> codes.contains(permission.code())).orElse(false));
    }

    @Transactional(readOnly = true)
    public boolean isMember(UUID organizationId, UUID userId) {
        return granted(organizationId, membership(organizationId, userId).isPresent());
    }

    /** Prevents role changes or removal until the protected write commits. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean lockMembershipForAuthorization(UUID organizationId, UUID userId) {
        return organizationMemberRepository.lockMembershipForAuthorization(organizationId, userId);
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
    private boolean granted(UUID organizationId, boolean answer) {
        if (answer) {
            enterTenant(organizationId);
        }
        return answer;
    }

    /** The only place a tenant is entered - and charged (ADR-036): AFTER access was granted, never from the path. */
    private void enterTenant(UUID organizationId) {
        TenantContext.enter(organizationId);
        tenantRateLimit.charge(organizationId);
    }

    /** Cache key {@code organizationId:userId} - also its wire form for cross-instance invalidation. */
    record MemberKey(UUID organizationId, UUID userId) {

        static MemberKey parse(String raw) {
            String[] parts = raw.split(":", 2);
            return new MemberKey(UUID.fromString(parts[0]), UUID.fromString(parts[1]));
        }

        @Override
        public String toString() {
            return organizationId + ":" + userId;
        }
    }

    /**
     * Membership + permission codes (ADR-034). Through the cache ONLY in a
     * read-only transaction (or none): every request that WRITES runs in a
     * read-write transaction and gets the database's answer - a stale entry can
     * never authorize a write, at worst a read for up to the TTL if an
     * invalidation was lost.
     */
    private Optional<Set<String>> membership(UUID organizationId, UUID userId) {
        boolean authoritative = TransactionSynchronizationManager.isActualTransactionActive()
                && !TransactionSynchronizationManager.isCurrentTransactionReadOnly();
        if (authoritative) {
            return organizationMemberRepository.permissionsOfMember(organizationId, userId);
        }
        return memberships.get(new MemberKey(organizationId, userId),
                k -> organizationMemberRepository.permissionsOfMember(k.organizationId(), k.userId()));
    }

    /** Call after EVERY change to a membership (join, role change, leave/removal). */
    public void membershipChanged(UUID organizationId, UUID userId) {
        memberships.invalidateOnWrite(new MemberKey(organizationId, userId));
    }
}
