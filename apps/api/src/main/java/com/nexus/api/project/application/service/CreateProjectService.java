package com.nexus.api.project.application.service;

import com.nexus.api.organization.application.service.OrganizationAccessDeniedException;
import com.nexus.api.organization.application.service.OrganizationAccessService;
import com.nexus.api.organization.application.service.OrganizationPermission;
import com.nexus.api.project.application.command.CreateProjectCommand;
import com.nexus.api.project.application.event.ProjectCreated;
import com.nexus.api.project.domain.model.Project;
import com.nexus.api.project.domain.model.ProjectMember;
import com.nexus.api.project.domain.model.ProjectVisibility;
import com.nexus.api.project.domain.repository.ProjectMemberRepository;
import com.nexus.api.project.domain.repository.ProjectRepository;
import com.nexus.api.project.domain.valueobject.ProjectKey;
import java.time.Instant;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Creates a project within an organization. Depends directly on
 * {@code organization.application.service.OrganizationAccessService} - a
 * cross-context dependency on another module's APPLICATION-layer type,
 * which ADR-001 explicitly allows (what it forbids is reaching into
 * another module's {@code domain.repository} or JPA entities directly).
 *
 * <p>Reusing {@code getForMember} here does double duty: it confirms the
 * organization exists AND that the caller is a member of it, in one call -
 * exactly the check a project shouldn't be creatable without.
 */
@Service
public class CreateProjectService {

    private final ProjectRepository projectRepository;
    private final ProjectMemberRepository projectMemberRepository;
    private final OrganizationAccessService organizationAccessService;
    private final ApplicationEventPublisher eventPublisher;

    public CreateProjectService(
            ProjectRepository projectRepository,
            ProjectMemberRepository projectMemberRepository,
            OrganizationAccessService organizationAccessService,
            ApplicationEventPublisher eventPublisher) {
        this.projectRepository = projectRepository;
        this.projectMemberRepository = projectMemberRepository;
        this.organizationAccessService = organizationAccessService;
        this.eventPublisher = eventPublisher;
    }

    @Transactional
    public CreatedProject handle(CreateProjectCommand command) {
        // 404 if the org doesn't exist or the caller isn't a member (a non-member
        // can't even discover whether a key is taken); 403 if they are a member
        // whose role cannot create projects (ADR-013).
        organizationAccessService.requirePermission(
                command.organizationId(), command.creatorUserId(), OrganizationPermission.PROJECT_CREATE);

        ProjectKey key = ProjectKey.of(command.key());

        if (projectRepository.existsByOrganizationIdAndKey(command.organizationId(), key)) {
            throw new ProjectKeyAlreadyInUseException(key.value());
        }

        ProjectVisibility visibility = command.visibility() == null || command.visibility().isBlank()
                ? ProjectVisibility.PRIVATE
                : ProjectVisibility.parse(command.visibility());
        Project project = Project.create(command.organizationId(), command.name(), key, command.description(), visibility);
        Project saved = projectRepository.save(project);

        UUID membershipId = organizationAccessService.lockMembershipId(command.organizationId(), command.creatorUserId())
                .orElseThrow(OrganizationAccessDeniedException::new);
        projectMemberRepository.save(ProjectMember.join(saved.id(), command.creatorUserId(), membershipId));

        eventPublisher.publishEvent(new ProjectCreated(
                saved.organizationId(), saved.id(), saved.name(), saved.key().value(), Instant.now()));

        return new CreatedProject(saved.id(), saved.organizationId(), saved.name(), saved.key().value(),
                saved.visibility().name());
    }

    public record CreatedProject(UUID id, UUID organizationId, String name, String key, String visibility) {
    }
}
