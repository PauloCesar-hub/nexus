package com.nexus.api.project.application.service;

import com.nexus.api.identity.application.query.UserDirectory;
import com.nexus.api.organization.application.service.OrganizationAccessService;
import com.nexus.api.project.application.event.ProjectMembershipChanged;
import com.nexus.api.project.application.event.ProjectRepositoryChanged;
import com.nexus.api.project.application.event.ProjectVisibilityChanged;
import com.nexus.api.project.application.event.ProjectArchiveChanged;
import com.nexus.api.project.domain.model.Project;
import com.nexus.api.project.domain.model.ProjectMember;
import com.nexus.api.project.domain.model.ProjectVisibility;
import com.nexus.api.project.domain.repository.ProjectMemberRepository;
import com.nexus.api.project.domain.repository.ProjectRepository;
import com.nexus.api.project.domain.valueobject.RepositoryUrl;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Project visibility and project membership (ROADMAP 2.3, ADR-014). Managing
 * requires {@code project.manage} (OWNER/ADMIN); any project member may leave.
 * Order everywhere: can see the project (404) -> may manage it (403) -> act.
 */
@Service
public class ProjectMembershipService {

    private final ProjectAccessService projectAccessService;
    private final OrganizationAccessService organizationAccessService;
    private final ProjectRepository projectRepository;
    private final ProjectMemberRepository memberRepository;
    private final UserDirectory userDirectory;
    private final ApplicationEventPublisher eventPublisher;

    public ProjectMembershipService(ProjectAccessService projectAccessService,
                                    OrganizationAccessService organizationAccessService,
                                    ProjectRepository projectRepository, ProjectMemberRepository memberRepository,
                                    UserDirectory userDirectory, ApplicationEventPublisher eventPublisher) {
        this.projectAccessService = projectAccessService;
        this.organizationAccessService = organizationAccessService;
        this.projectRepository = projectRepository;
        this.memberRepository = memberRepository;
        this.userDirectory = userDirectory;
        this.eventPublisher = eventPublisher;
    }

    @Transactional
    public Project changeVisibility(UUID projectId, UUID callerId, String rawVisibility) {
        ProjectVisibility visibility = ProjectVisibility.parse(rawVisibility);
        Project project = projectAccessService.requireManage(projectId, callerId);
        ProjectVisibility old = project.visibility();
        if (old == visibility) {
            return project;
        }
        project.changeVisibility(visibility);
        Project saved = projectRepository.save(project);
        projectAccessService.factsChanged(projectId);   // cached facts (ADR-033)
        eventPublisher.publishEvent(new ProjectVisibilityChanged(
                project.organizationId(), projectId, old.name(), visibility.name(), callerId, Instant.now()));
        return saved;
    }

    @Transactional
    public ProjectMember add(UUID projectId, UUID callerId, String email) {
        Project project = projectAccessService.requireManage(projectId, callerId);
        UUID userId = userDirectory.findActiveUserIdByEmail(email).orElseThrow(ProjectUserNotFoundException::new);
        UUID membershipId = organizationAccessService.lockMembershipId(project.organizationId(), userId)
                .orElseThrow(ProjectUserNotFoundException::new);
        if (memberRepository.existsByProjectIdAndUserId(projectId, userId)) {
            throw new AlreadyProjectMemberException();
        }
        ProjectMember member = memberRepository.save(ProjectMember.join(projectId, userId, membershipId));
        eventPublisher.publishEvent(new ProjectMembershipChanged(projectId, userId, true, callerId, Instant.now()));
        return member;
    }

    /** Removing yourself = leaving the project: needs only that you can see it. */
    @Transactional
    public void remove(UUID projectId, UUID callerId, UUID targetUserId) {
        if (callerId.equals(targetUserId)) {
            projectAccessService.getForMember(projectId, callerId);
        } else {
            projectAccessService.requireManage(projectId, callerId);
        }
        ProjectMember member = memberRepository.findByProjectIdAndUserId(projectId, targetUserId)
                .orElseThrow(ProjectMemberNotFoundException::new);
        memberRepository.delete(member);
        eventPublisher.publishEvent(new ProjectMembershipChanged(projectId, targetUserId, false, callerId, Instant.now()));
    }

    /** Sets, replaces or (null or blank) removes the repository link; project managers only (ADR-074). */
    @Transactional
    public Project changeRepository(UUID projectId, UUID callerId, String rawUrl) {
        projectAccessService.lockForManagedOperationalWrite(projectId, callerId);   // access before the input is judged
        RepositoryUrl url = rawUrl == null || rawUrl.isBlank() ? null : RepositoryUrl.of(rawUrl);
        Project project = projectAccessService.getForMember(projectId, callerId);
        if (Objects.equals(project.repositoryUrl(), url)) {
            return project;
        }
        project.linkRepository(url);
        Project saved = projectRepository.save(project);
        eventPublisher.publishEvent(new ProjectRepositoryChanged(projectId, url != null, callerId, Instant.now()));
        return saved;
    }

    /** Archive (read-only, hidden from default listings) or restore; project managers only (ADR-017). */
    @Transactional
    public Project setArchived(UUID projectId, UUID callerId, boolean archived) {
        Project project = projectAccessService.requireManage(projectId, callerId);
        if (project.isArchived() == archived) {
            return project;
        }
        if (archived) {
            project.archive();
        } else {
            project.restore();
        }
        Project saved = projectRepository.save(project);
        projectAccessService.factsChanged(projectId);   // cached facts (ADR-033)
        eventPublisher.publishEvent(new ProjectArchiveChanged(projectId, archived, callerId, Instant.now()));
        return saved;
    }
}
