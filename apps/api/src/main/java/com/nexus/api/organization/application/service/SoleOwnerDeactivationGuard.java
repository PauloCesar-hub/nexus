package com.nexus.api.organization.application.service;

import com.nexus.api.identity.application.service.AccountDeactivationGuard;
import com.nexus.api.organization.domain.repository.OrganizationMemberRepository;
import com.nexus.api.organization.domain.repository.OrganizationRepository;
import com.nexus.api.organization.domain.repository.RoleRepository;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * A user who is the ONLY owner of an organization may not deactivate their
 * account: the organization would be left with nobody able to manage it
 * (ADR-019).
 *
 * <p>Same discipline as the last-OWNER rule in
 * {@link OrganizationMembershipService} (ADR-013): each organization is locked
 * ({@code SELECT ... FOR UPDATE}) before its owners are counted, so a
 * concurrent "the other owner leaves" cannot slip between the count and the
 * deactivation. Locks are taken in organization-id order, so two guards never
 * deadlock each other; membership changes lock a single organization.
 */
@Service
public class SoleOwnerDeactivationGuard implements AccountDeactivationGuard {

    private final OrganizationRepository organizationRepository;
    private final OrganizationMemberRepository memberRepository;
    private final RoleRepository roleRepository;

    public SoleOwnerDeactivationGuard(OrganizationRepository organizationRepository,
                                      OrganizationMemberRepository memberRepository,
                                      RoleRepository roleRepository) {
        this.organizationRepository = organizationRepository;
        this.memberRepository = memberRepository;
        this.roleRepository = roleRepository;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean blocksDeactivation(UUID userId) {
        UUID ownerRoleId = roleRepository.findByName(OrganizationRole.OWNER.name())
                .orElseThrow(() -> new IllegalStateException("OWNER role not seeded - check V2__seed_roles.sql"))
                .id();
        for (UUID organizationId : memberRepository.findOrganizationIdsByUserAndRole(userId, ownerRoleId)) {
            organizationRepository.lockById(organizationId);
            if (!memberRepository.hasOtherActiveMemberWithRole(organizationId, ownerRoleId, userId)) {
                return true;
            }
        }
        return false;
    }
}
