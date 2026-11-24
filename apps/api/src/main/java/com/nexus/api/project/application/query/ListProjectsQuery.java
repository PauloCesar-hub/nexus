package com.nexus.api.project.application.query;

import com.nexus.api.organization.application.service.OrganizationAccessService;
import com.nexus.api.organization.application.service.OrganizationPermission;
import com.nexus.api.project.domain.model.Project;
import com.nexus.api.project.domain.repository.ProjectRepository;
import com.nexus.api.shared.application.pagination.Pagination;
import com.nexus.api.shared.application.pagination.Slice;
import com.nexus.api.shared.domain.pagination.Keyset;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@code GET /organizations/{id}/projects} (ROADMAP 2.1, ADR-012). Membership
 * check first: an organization the caller cannot see is the same 404 as one
 * that does not exist.
 */
@Service
public class ListProjectsQuery {

    private final OrganizationAccessService organizationAccessService;
    private final ProjectRepository projectRepository;

    public ListProjectsQuery(OrganizationAccessService organizationAccessService, ProjectRepository projectRepository) {
        this.organizationAccessService = organizationAccessService;
        this.projectRepository = projectRepository;
    }

    @Transactional(readOnly = true)
    public Slice<Project> list(UUID organizationId, UUID callerId, boolean archived, Integer requestedLimit,
                               String cursor) {
        organizationAccessService.getForMember(organizationId, callerId);
        // ADR-014: OWNER/ADMIN see every project; others see ORGANIZATION ones
        // plus the PRIVATE ones they belong to - filtered in the same query.
        boolean seesAll = organizationAccessService.hasPermission(
                organizationId, callerId, OrganizationPermission.PROJECT_MANAGE);
        int limit = Pagination.limit(requestedLimit);
        String fingerprint = Pagination.fingerprint("projects", organizationId, callerId, archived);
        Keyset after = Pagination.decode(cursor, fingerprint);
        return Pagination.slice(
                projectRepository.findPageVisibleTo(organizationId, callerId, seesAll, archived, after, limit + 1), limit,
                project -> new Keyset(project.createdAt(), project.id()), fingerprint);
    }
}
