package com.nexus.api.project.application.query;

import com.nexus.api.identity.application.query.UserDirectory;
import com.nexus.api.identity.application.query.UserSummary;
import com.nexus.api.project.application.service.ProjectAccessService;
import com.nexus.api.project.domain.model.ProjectMember;
import com.nexus.api.project.domain.repository.ProjectMemberRepository;
import com.nexus.api.shared.application.pagination.Pagination;
import com.nexus.api.shared.application.pagination.Slice;
import com.nexus.api.shared.domain.pagination.Keyset;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** {@code GET /projects/{id}/members}: anyone who can see the project (ADR-014); users batch-loaded. */
@Service
public class ListProjectMembersQuery {

    private final ProjectAccessService projectAccessService;
    private final ProjectMemberRepository memberRepository;
    private final UserDirectory userDirectory;

    public ListProjectMembersQuery(ProjectAccessService projectAccessService, ProjectMemberRepository memberRepository,
                                   UserDirectory userDirectory) {
        this.projectAccessService = projectAccessService;
        this.memberRepository = memberRepository;
        this.userDirectory = userDirectory;
    }

    @Transactional(readOnly = true)
    public Slice<ProjectMemberView> list(UUID projectId, UUID callerId, Integer requestedLimit, String cursor) {
        projectAccessService.getForMember(projectId, callerId);
        int limit = Pagination.limit(requestedLimit);
        String fingerprint = Pagination.fingerprint("project-members", projectId);
        Keyset after = Pagination.decode(cursor, fingerprint);
        Slice<ProjectMember> page = Pagination.slice(memberRepository.findPage(projectId, after, limit + 1), limit,
                m -> new Keyset(m.createdAt(), m.id()), fingerprint);
        Map<UUID, UserSummary> users = userDirectory.summariesOf(
                page.items().stream().map(ProjectMember::userId).toList());
        return new Slice<>(page.items().stream().map(m -> {
            UserSummary u = users.get(m.userId());
            return new ProjectMemberView(m.userId(), u == null ? null : u.email(), u == null ? null : u.displayName(),
                    m.createdAt());
        }).toList(), page.nextCursor());
    }
}
