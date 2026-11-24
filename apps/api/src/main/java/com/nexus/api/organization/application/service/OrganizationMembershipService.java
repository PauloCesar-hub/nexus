package com.nexus.api.organization.application.service;

import com.nexus.api.identity.application.query.UserDirectory;
import com.nexus.api.organization.application.event.MemberRemovedFromOrganization;
import com.nexus.api.organization.application.event.MemberJoinedOrganization;
import com.nexus.api.organization.application.event.MemberRoleChanged;
import com.nexus.api.organization.domain.model.OrganizationMember;
import com.nexus.api.organization.domain.model.Role;
import com.nexus.api.organization.domain.repository.OrganizationMemberRepository;
import com.nexus.api.organization.domain.repository.OrganizationRepository;
import com.nexus.api.organization.domain.repository.RoleRepository;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Add / re-role / remove / leave (ROADMAP 2.2, ADR-013).
 *
 * <p>Every operation follows the same order, and the order is the design:
 * <ol>
 *   <li>caller is a member, else 404 (no tenant existence leak);</li>
 *   <li>lock the organization row - serialises membership changes per org;</li>
 *   <li>check the caller's permissions UNDER the lock (a caller demoted a
 *       millisecond earlier must not complete an owner-level action);</li>
 *   <li>check "at least one OWNER remains" UNDER the lock (otherwise two
 *       owners demoting each other concurrently both succeed);</li>
 *   <li>write, then publish the event.</li>
 * </ol>
 * ADMIN manages MEMBER/ADMIN; anything that grants, revokes or removes OWNER
 * needs {@code owner.manage}. Anyone may leave, subject to the OWNER rule.
 */
@Service
public class OrganizationMembershipService {

    private final OrganizationAccessService accessService;
    private final OrganizationRepository organizationRepository;
    private final OrganizationMemberRepository memberRepository;
    private final RoleRepository roleRepository;
    private final UserDirectory userDirectory;
    private final ApplicationEventPublisher eventPublisher;

    public OrganizationMembershipService(OrganizationAccessService accessService,
                                         OrganizationRepository organizationRepository,
                                         OrganizationMemberRepository memberRepository,
                                         RoleRepository roleRepository,
                                         UserDirectory userDirectory,
                                         ApplicationEventPublisher eventPublisher) {
        this.accessService = accessService;
        this.organizationRepository = organizationRepository;
        this.memberRepository = memberRepository;
        this.roleRepository = roleRepository;
        this.userDirectory = userDirectory;
        this.eventPublisher = eventPublisher;
    }

    @Transactional
    public OrganizationMember add(UUID organizationId, UUID callerId, String email, String roleName) {
        OrganizationRole role = OrganizationRole.parse(roleName);
        Optional<UUID> lockedOwner = Optional.empty();
        if (role == OrganizationRole.OWNER) {
            accessService.requirePermission(organizationId, callerId, OrganizationPermission.OWNER_MANAGE);
            lockedOwner = userDirectory.findActiveUserIdByEmail(email).filter(userDirectory::lockActiveUser);
        }
        lockAsMember(organizationId, callerId);
        accessService.requirePermission(organizationId, callerId, OrganizationPermission.MEMBER_MANAGE);
        if (role == OrganizationRole.OWNER) {
            accessService.requirePermission(organizationId, callerId, OrganizationPermission.OWNER_MANAGE);
        }

        Optional<UUID> candidate = role == OrganizationRole.OWNER
                ? lockedOwner : userDirectory.findActiveUserIdByEmail(email);
        UUID userId = candidate.orElseThrow(UserToAddNotFoundException::new);
        if (memberRepository.existsByOrganizationIdAndUserId(organizationId, userId)) {
            throw new AlreadyMemberException();
        }
        Role roleEntity = role(role);
        OrganizationMember member = memberRepository.save(OrganizationMember.join(organizationId, userId, roleEntity.id()));
        accessService.membershipChanged(organizationId, userId);   // cached authorization (ADR-034)

        eventPublisher.publishEvent(new MemberJoinedOrganization(organizationId, userId, roleEntity.id(), Instant.now()));
        return member;
    }

    @Transactional
    public OrganizationMember changeRole(UUID organizationId, UUID callerId, UUID targetUserId, String roleName) {
        OrganizationRole newRole = OrganizationRole.parse(roleName);
        boolean activeOwner = false;
        if (newRole == OrganizationRole.OWNER) {
            accessService.getForMember(organizationId, callerId);
            activeOwner = userDirectory.lockActiveUser(targetUserId);
        }
        lockAsMember(organizationId, callerId);
        accessService.requirePermission(organizationId, callerId, OrganizationPermission.MEMBER_MANAGE);

        OrganizationMember target = memberRepository.findByOrganizationIdAndUserId(organizationId, targetUserId)
                .orElseThrow(MemberNotFoundException::new);
        OrganizationRole oldRole = roleOf(target);
        if (oldRole == newRole) {
            return target;
        }
        if (oldRole == OrganizationRole.OWNER || newRole == OrganizationRole.OWNER) {
            accessService.requirePermission(organizationId, callerId, OrganizationPermission.OWNER_MANAGE);
        }
        if (newRole == OrganizationRole.OWNER && !activeOwner) {
            throw new MemberNotFoundException();
        }
        if (oldRole == OrganizationRole.OWNER) {
            requireAnotherOwner(organizationId, targetUserId);
        }

        target.changeRole(role(newRole).id());
        OrganizationMember saved = memberRepository.save(target);
        accessService.membershipChanged(organizationId, targetUserId);   // role -> permissions changed (ADR-034)
        eventPublisher.publishEvent(new MemberRoleChanged(
                organizationId, targetUserId, oldRole.name(), newRole.name(), callerId, Instant.now()));
        return saved;
    }

    /** Removing yourself = leaving: needs no permission, only the OWNER rule. */
    @Transactional
    public void remove(UUID organizationId, UUID callerId, UUID targetUserId) {
        lockAsMember(organizationId, callerId);
        boolean leaving = callerId.equals(targetUserId);
        if (!leaving) {
            accessService.requirePermission(organizationId, callerId, OrganizationPermission.MEMBER_MANAGE);
        }

        OrganizationMember target = memberRepository.findByOrganizationIdAndUserId(organizationId, targetUserId)
                .orElseThrow(MemberNotFoundException::new);
        OrganizationRole role = roleOf(target);
        if (role == OrganizationRole.OWNER) {
            if (!leaving) {
                accessService.requirePermission(organizationId, callerId, OrganizationPermission.OWNER_MANAGE);
            }
            requireAnotherOwner(organizationId, targetUserId);
        }

        memberRepository.delete(target);
        accessService.membershipChanged(organizationId, targetUserId);   // revocation (ADR-034)
        eventPublisher.publishEvent(new MemberRemovedFromOrganization(
                organizationId, targetUserId, role.name(), callerId, Instant.now()));
    }

    // --- helpers

    /** 404 for strangers, then SELECT ... FOR UPDATE on the organization row. */
    private void lockAsMember(UUID organizationId, UUID callerId) {
        accessService.getForMember(organizationId, callerId);
        organizationRepository.lockById(organizationId).orElseThrow(OrganizationAccessDeniedException::new);
    }

    /** Must run under the organization lock. */
    private void requireAnotherOwner(UUID organizationId, UUID targetUserId) {
        if (!memberRepository.hasOtherActiveMemberWithRole(organizationId, role(OrganizationRole.OWNER).id(), targetUserId)) {
            throw new LastOwnerException();
        }
    }

    private OrganizationRole roleOf(OrganizationMember member) {
        return OrganizationRole.parse(roleRepository.findById(member.roleId())
                .orElseThrow(() -> new IllegalStateException("member has an unknown role id"))
                .name());
    }

    private Role role(OrganizationRole role) {
        return roleRepository.findByName(role.name())
                .orElseThrow(() -> new IllegalStateException(role + " role not seeded - check V2__seed_roles.sql"));
    }
}
