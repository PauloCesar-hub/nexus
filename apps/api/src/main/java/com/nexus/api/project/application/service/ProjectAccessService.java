package com.nexus.api.project.application.service;

import com.nexus.api.organization.application.service.OrganizationAccessService;
import com.nexus.api.organization.application.service.OrganizationPermission;
import com.nexus.api.project.domain.model.Project;
import com.nexus.api.project.domain.model.ProjectVisibility;
import com.nexus.api.project.domain.repository.ProjectMemberRepository;
import com.nexus.api.project.domain.repository.ProjectRepository;
import com.nexus.api.shared.application.cache.CacheAside;
import com.nexus.api.shared.application.cache.Caches;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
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
    private final CacheAside<UUID, ProjectFacts> facts;

    public ProjectAccessService(ProjectRepository projectRepository, ProjectMemberRepository projectMemberRepository,
                                OrganizationAccessService organizationAccessService,
                                Caches caches) {
        this.projectRepository = projectRepository;
        this.projectMemberRepository = projectMemberRepository;
        this.organizationAccessService = organizationAccessService;
        // Hot path of every issue request and every realtime message (ADR-033). Absent
        // projects are cached briefly too, so made-up ids cannot hammer the database.
        this.facts = caches.create("project-facts", Duration.ofSeconds(30), Duration.ofSeconds(5), 50_000,
                UUID::fromString);
    }

    /** Facts of a project, through the cache. */
    private Optional<ProjectFacts> facts(UUID projectId) {
        return facts.get(projectId, id -> projectRepository.findById(id).map(ProjectFacts::of));
    }

    /**
     * Call after ANY change to a project's facts (visibility, archive/restore,
     * creation): evicts now, again after commit, and on the other instances.
     */
    public void factsChanged(UUID projectId) {
        facts.invalidateOnWrite(projectId);
    }

    /**
     * @throws ProjectAccessDeniedException if the project doesn't exist, or the
     *         caller cannot see it (not in its organization, or PRIVATE and not
     *         a project member without project.manage) - all the exact same
     *         exception, deliberately.
     */
    @Transactional(readOnly = true)
    public Project getForMember(UUID projectId, UUID requestingUserId) {
        Project project = projectRepository.findById(projectId).orElseThrow(ProjectAccessDeniedException::new);
        if (!isVisibleTo(ProjectFacts.of(project), requestingUserId)) {
            // Same exception (-> same 404) whether the caller is outside the
            // organization or the project is PRIVATE to them (ADR-014).
            throw new ProjectAccessDeniedException();
        }
        return project;
    }

    /** {@link #getForMember} as a {@link ProjectRef}, for other contexts (ROADMAP 2.9). */
    @Transactional(readOnly = true)
    public ProjectRef refForMember(UUID projectId, UUID requestingUserId) {
        return toRef(getForMember(projectId, requestingUserId));
    }

    /** {@link #requireManage} as a {@link ProjectRef}: 404 if invisible, 403 if not a manager. */
    @Transactional(readOnly = true)
    public ProjectRef refForManager(UUID projectId, UUID requestingUserId) {
        return toRef(requireManage(projectId, requestingUserId));
    }

    /** {@link #requireWritable} as a {@link ProjectRef}: 404 if invisible, 409 if archived. */
    @Transactional(propagation = Propagation.MANDATORY)
    public ProjectRef refForWrite(UUID projectId, UUID requestingUserId) {
        return toRef(requireWritable(projectId, requestingUserId));
    }

    /** Checks manager access again after acquiring the locks needed for an operational write. */
    @Transactional(propagation = Propagation.MANDATORY)
    public ProjectRef lockForManagedOperationalWrite(UUID projectId, UUID callerId) {
        refForManager(projectId, callerId);
        lockForOperationalWrite(projectId, callerId);
        return refForManager(projectId, callerId);
    }

    /** Locks and revalidates visibility before an operational write reads its target. */
    @Transactional(propagation = Propagation.MANDATORY)
    public ProjectRef lockForOperationalWrite(UUID projectId, UUID callerId) {
        Project project = getForMember(projectId, callerId);
        requireActive(projectId);
        if (!organizationAccessService.lockMembershipForAuthorization(project.organizationId(), callerId)) {
            throw new ProjectAccessDeniedException();
        }
        projectRepository.refresh(project);
        if (!isVisibleTo(ProjectFacts.of(project), callerId)) {
            throw new ProjectAccessDeniedException();
        }
        return toRef(project);
    }

    /**
     * Non-throwing {@link #canSee} that also hands back the project's ref, so
     * callers need no second read (ROADMAP 2.9). Empty = missing or invisible.
     */
    @Transactional(readOnly = true)
    public Optional<ProjectRef> visibleRef(UUID projectId, UUID userId) {
        return facts(projectId).filter(f -> isVisibleTo(f, userId)).map(ProjectAccessService::toRef);
    }

    /**
     * Locks an active project until the transaction finishes. A missing or archived project returns
     * false so system consumers can skip the write and still record the outcome.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean lockActive(UUID projectId) {
        return projectRepository.lockActive(projectId);
    }

    /**
     * Does the project belong to that organization? For system consumers that
     * must stay inside one tenant (ADR-022) - no visibility check, no tenant entered.
     */
    @Transactional(readOnly = true)
    public boolean isInOrganization(UUID projectId, UUID organizationId) {
        return facts(projectId).map(f -> f.organizationId().equals(organizationId)).orElse(false);
    }

    private static ProjectRef toRef(Project project) {
        return toRef(ProjectFacts.of(project));
    }

    private static ProjectRef toRef(ProjectFacts facts) {
        return new ProjectRef(facts.id(), facts.organizationId(), facts.key(), facts.archived());
    }

    /**
     * THE visibility rule (ADR-014), as a plain boolean. Deliberately free of
     * exceptions: catching an exception thrown by another {@code @Transactional}
     * bean marks the surrounding transaction rollback-only, so a "false" answer
     * obtained that way silently rolled back the caller's writes (found by
     * IssueEditingIntegrationTest#leavingTheOrganizationUnassigns, ADR-015).
     */
    private boolean isVisibleTo(ProjectFacts project, UUID userId) {
        // Membership and permissions are NOT cached (that is ROADMAP 6.4): only the project's own facts are.
        if (!organizationAccessService.isMember(project.organizationId(), userId)) {
            return false;
        }
        return project.visibility() == ProjectVisibility.ORGANIZATION
                || projectMemberRepository.existsByProjectIdAndUserId(project.id(), userId)
                || organizationAccessService.hasPermission(
                        project.organizationId(), userId, OrganizationPermission.PROJECT_MANAGE);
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

    /** Non-throwing visibility check, e.g. "may this user be assigned issues here?" (ADR-015). */
    @Transactional(readOnly = true)
    public boolean canSee(UUID projectId, UUID userId) {
        return facts(projectId).map(f -> isVisibleTo(f, userId)).orElse(false);
    }

    /** Non-throwing: may this user manage the project (project.manage in its organization)? */
    @Transactional(readOnly = true)
    public boolean canManage(UUID projectId, UUID userId) {
        return facts(projectId)
                .map(f -> organizationAccessService.hasPermission(f.organizationId(), userId,
                        OrganizationPermission.PROJECT_MANAGE))
                .orElse(false);
    }

    /**
     * Visible (404) and NOT archived (409 project_archived): for every CONTENT
     * write - issues, comments, labels (ADR-017). Access governance (members,
     * visibility, archive/restore itself) stays possible while archived.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Project requireWritable(UUID projectId, UUID requestingUserId) {
        Project project = getForMember(projectId, requestingUserId);
        requireActive(project.id());
        return project;
    }

    /** @throws ProjectArchivedException if the project is archived (caller already checked visibility). */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireActive(UUID projectId) {
        if (!lockActive(projectId)) {
            throw new ProjectArchivedException();
        }
    }
}
