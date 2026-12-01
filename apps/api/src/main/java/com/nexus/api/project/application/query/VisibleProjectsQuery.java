package com.nexus.api.project.application.query;

import com.nexus.api.organization.application.service.OrganizationAccessService;
import com.nexus.api.organization.application.service.OrganizationPermission;
import com.nexus.api.project.domain.model.Project;
import com.nexus.api.project.domain.repository.ProjectRepository;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The ONLY source of "which projects may this caller's overview cover?" (ADR-069). Other contexts
 * filter their own tables by these ids, and never repeat the visibility rule (ADR-014). It is the
 * rule of {@link ListProjectsQuery}, without archived projects.
 */
@Service
public class VisibleProjectsQuery {

    public static final int MAX_PROJECTS = 200;

    private final OrganizationAccessService organizationAccessService;
    private final ProjectRepository projectRepository;

    public VisibleProjectsQuery(OrganizationAccessService organizationAccessService,
                                ProjectRepository projectRepository) {
        this.organizationAccessService = organizationAccessService;
        this.projectRepository = projectRepository;
    }

    /**
     * Newest first, at most {@link #MAX_PROJECTS}.
     *
     * @throws com.nexus.api.organization.application.service.OrganizationAccessDeniedException
     *         if the organization does not exist or the caller is not a member (the same 404)
     */
    @Transactional(readOnly = true)
    public VisibleProjects of(UUID organizationId, UUID callerId) {
        organizationAccessService.getForMember(organizationId, callerId);
        boolean seesAll = organizationAccessService.hasPermission(
                organizationId, callerId, OrganizationPermission.PROJECT_MANAGE);
        List<Project> found = projectRepository.findPageVisibleTo(
                organizationId, callerId, seesAll, false, null, null, MAX_PROJECTS + 1);
        return new VisibleProjects(found.stream().limit(MAX_PROJECTS)
                .map(project -> new VisibleProject(project.id(), project.key().value(), project.name())).toList(),
                found.size() <= MAX_PROJECTS);
    }
}
