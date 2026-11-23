package com.nexus.api.organization.application.query;

import com.nexus.api.identity.application.query.UserDirectory;
import com.nexus.api.identity.application.query.UserSummary;
import com.nexus.api.organization.application.service.OrganizationAccessService;
import com.nexus.api.organization.application.service.OrganizationPermission;
import com.nexus.api.organization.domain.model.OrganizationMember;
import com.nexus.api.organization.domain.model.Role;
import com.nexus.api.organization.domain.repository.OrganizationMemberRepository;
import com.nexus.api.organization.domain.repository.RoleRepository;
import com.nexus.api.shared.application.pagination.Pagination;
import com.nexus.api.shared.application.pagination.Slice;
import com.nexus.api.shared.domain.pagination.Keyset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@code GET /organizations/{id}/members} (ROADMAP 2.2): oldest member first,
 * keyset-paginated (ADR-012). Users and roles are loaded in ONE batch each per
 * page - never per member (N+1).
 */
@Service
public class ListMembersQuery {

    private final OrganizationAccessService accessService;
    private final OrganizationMemberRepository memberRepository;
    private final RoleRepository roleRepository;
    private final UserDirectory userDirectory;

    public ListMembersQuery(OrganizationAccessService accessService, OrganizationMemberRepository memberRepository,
                            RoleRepository roleRepository, UserDirectory userDirectory) {
        this.accessService = accessService;
        this.memberRepository = memberRepository;
        this.roleRepository = roleRepository;
        this.userDirectory = userDirectory;
    }

    @Transactional(readOnly = true)
    public Slice<MemberView> list(UUID organizationId, UUID callerId, Integer requestedLimit, String cursor) {
        accessService.requirePermission(organizationId, callerId, OrganizationPermission.MEMBER_READ);
        int limit = Pagination.limit(requestedLimit);
        String fingerprint = Pagination.fingerprint("members", organizationId);
        Keyset after = Pagination.decode(cursor, fingerprint);

        Slice<OrganizationMember> page = Pagination.slice(
                memberRepository.findPage(organizationId, after, limit + 1), limit,
                m -> new Keyset(m.createdAt(), m.id()), fingerprint);

        Map<UUID, UserSummary> users = userDirectory.summariesOf(
                page.items().stream().map(OrganizationMember::userId).toList());
        Map<UUID, String> roles = roleRepository.findAll().stream().collect(Collectors.toMap(Role::id, Role::name));

        List<MemberView> views = page.items().stream().map(m -> {
            UserSummary user = users.get(m.userId());
            return new MemberView(m.userId(), user == null ? null : user.email(),
                    user == null ? null : user.displayName(), roles.get(m.roleId()), m.createdAt());
        }).toList();
        return new Slice<>(views, page.nextCursor());
    }
}
