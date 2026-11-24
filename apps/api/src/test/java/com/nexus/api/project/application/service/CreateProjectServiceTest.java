package com.nexus.api.project.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.nexus.api.organization.application.service.OrganizationAccessDeniedException;
import com.nexus.api.organization.application.service.OrganizationAccessService;
import com.nexus.api.organization.application.service.OrganizationPermission;
import com.nexus.api.organization.domain.model.Organization;
import com.nexus.api.organization.domain.valueobject.Slug;
import com.nexus.api.project.application.command.CreateProjectCommand;
import com.nexus.api.project.application.event.ProjectCreated;
import com.nexus.api.project.domain.model.Project;
import com.nexus.api.project.domain.model.ProjectMember;
import com.nexus.api.project.domain.repository.ProjectMemberRepository;
import com.nexus.api.project.domain.repository.ProjectRepository;
import com.nexus.api.project.domain.valueobject.ProjectKey;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

@ExtendWith(MockitoExtension.class)
class CreateProjectServiceTest {

    @Mock
    private ProjectRepository projectRepository;

    @Mock
    private ProjectMemberRepository projectMemberRepository;

    @Mock
    private OrganizationAccessService organizationAccessService;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    @Test
    void createsProjectWhenCallerIsAnOrgMember() {
        UUID orgId = UUID.randomUUID();
        UUID creatorId = UUID.randomUUID();
        when(organizationAccessService.requirePermission(orgId, creatorId, OrganizationPermission.PROJECT_CREATE))
                .thenReturn(Organization.create("Acme", Slug.of("acme")));
        when(projectRepository.existsByOrganizationIdAndKey(orgId, ProjectKey.of("NEXUS"))).thenReturn(false);
        when(projectRepository.save(any(Project.class))).thenAnswer(inv -> inv.getArgument(0));
        when(projectMemberRepository.save(any(ProjectMember.class))).thenAnswer(inv -> inv.getArgument(0));

        when(organizationAccessService.lockMembershipId(orgId, creatorId)).thenReturn(Optional.of(UUID.randomUUID()));

        var service = new CreateProjectService(
                projectRepository, projectMemberRepository, organizationAccessService, eventPublisher);

        var result = service.handle(new CreateProjectCommand(orgId, "Nexus", "nexus", "desc", creatorId));

        assertThat(result.key()).isEqualTo("NEXUS");
        assertThat(result.organizationId()).isEqualTo(orgId);
        verify(projectMemberRepository).save(any(ProjectMember.class));
        verify(eventPublisher).publishEvent(any(ProjectCreated.class));
    }

    @Test
    void rejectsWhenCallerIsNotAnOrgMember() {
        UUID orgId = UUID.randomUUID();
        UUID outsiderId = UUID.randomUUID();
        when(organizationAccessService.requirePermission(orgId, outsiderId, OrganizationPermission.PROJECT_CREATE))
                .thenThrow(new OrganizationAccessDeniedException());

        var service = new CreateProjectService(
                projectRepository, projectMemberRepository, organizationAccessService, eventPublisher);

        assertThatThrownBy(() ->
                        service.handle(new CreateProjectCommand(orgId, "Nexus", "nexus", "desc", outsiderId)))
                .isInstanceOf(OrganizationAccessDeniedException.class);
    }

    @Test
    void rejectsDuplicateKeyWithinTheSameOrganization() {
        UUID orgId = UUID.randomUUID();
        UUID creatorId = UUID.randomUUID();
        when(organizationAccessService.requirePermission(orgId, creatorId, OrganizationPermission.PROJECT_CREATE))
                .thenReturn(Organization.create("Acme", Slug.of("acme")));
        when(projectRepository.existsByOrganizationIdAndKey(orgId, ProjectKey.of("NEXUS"))).thenReturn(true);

        var service = new CreateProjectService(
                projectRepository, projectMemberRepository, organizationAccessService, eventPublisher);

        assertThatThrownBy(() ->
                        service.handle(new CreateProjectCommand(orgId, "Nexus", "nexus", "desc", creatorId)))
                .isInstanceOf(ProjectKeyAlreadyInUseException.class);
    }
}
