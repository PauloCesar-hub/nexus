package com.nexus.api.project.application.service;

import com.nexus.api.organization.application.service.OrganizationAccessDeniedException;
import com.nexus.api.organization.application.service.OrganizationAccessService;
import com.nexus.api.organization.application.service.OrganizationPermission;
import com.nexus.api.project.domain.model.Project;
import com.nexus.api.project.domain.model.ProjectVisibility;
import com.nexus.api.project.domain.repository.ProjectMemberRepository;
import com.nexus.api.project.domain.repository.ProjectRepository;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * This is the pattern promised in {@code OrganizationAccessService}'s
 * Javadoc: resolve the resource FIRST (to learn which organization it
 * belongs to), THEN confirm the caller is a member of THAT organization -
 * not just "a valid token exists" and not "a member of some organization".
 *
 * <p>Today this is org-membership only, matching {@code ProjectMember}'s
 * Javadoc: any member of the owning organization can read any project in
 * it. Per-project membership enforcement, if it's ever needed, is an
 * additional check inserted here, not a redesign of this method's shape.
 */
@Service
public class ProjectAccessService {

    private final ProjectRepository projectRepository;
    private final ProjectMemberRepository projectMemberRepository;
    private final OrganizationAccessService organizationAccessService;

    public ProjectAccessService(ProjectRepository projectRepository, ProjectMemberRepository projectMemberRepository,
                                OrganizationAccessService organizationAccessService) {
        this.projectRepository = projectRepository;
        this.projectMemberRepository = projectMemberRepository;
        this.organizationAccessService = organizationAccessService;
    }

    /**
     * @throws ProjectAccessDeniedException if the project doesn't exist, or
     *         exists but {@code requestingUserId} isn't a member of the
     *         organization that owns it - both cases produce the exact same
     *         exception, deliberately.
     */
    @Transactional(readOnly = true)
    public Project getForMember(UUID projectId, UUID requestingUserId) {
        Project project = projectRepository.findById(projectId).orElseThrow(ProjectAccessDeniedException::new);

        try {
            organizationAccessService.getForMember(project.organizationId(), requestingUserId);
        } catch (OrganizationAccessDeniedException notAMemberOfThisProjectsOrg) {
            // Deliberately re-thrown as a Project-specific exception rather
            // than left as-is: from the caller's point of view this is a
            // project access problem, and the REST layer for /projects
            // shouldn't need to know or care that the check happened to be
            // implemented in terms of Organization underneath.
            throw new ProjectAccessDeniedException();
        }

        // ADR-014: a PRIVATE project is invisible - the same 404 as a nonexistent
        // one - unless the caller is a project member or may manage all projects.
        if (project.visibility() == ProjectVisibility.PRIVATE
                && !projectMemberRepository.existsByProjectIdAndUserId(projectId, requestingUserId)
                && !organizationAccessService.hasPermission(
                        project.organizationId(), requestingUserId, OrganizationPermission.PROJECT_MANAGE)) {
            throw new ProjectAccessDeniedException();
        }

        return project;
    }

    /**
     * Visible (404 otherwise) AND the caller may manage projects in its
     * organization (403 otherwise): visibility and project membership changes.
     */
    @Transactional(readOnly = true)
    public Project requireManage(UUID projectId, UUID requestingUserId) {
        Project project = getForMember(projectId, requestingUserId);
        organizationAccessService.requirePermission(
                project.organizationId(), requestingUserId, OrganizationPermission.PROJECT_MANAGE);
        return project;
    }
}
