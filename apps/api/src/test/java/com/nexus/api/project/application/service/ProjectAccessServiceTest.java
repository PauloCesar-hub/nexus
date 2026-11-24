package com.nexus.api.project.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.nexus.api.organization.application.service.OrganizationAccessService;
import com.nexus.api.organization.application.service.OrganizationPermission;
import com.nexus.api.project.domain.model.Project;
import com.nexus.api.project.domain.model.ProjectVisibility;
import com.nexus.api.project.domain.repository.ProjectMemberRepository;
import com.nexus.api.project.domain.repository.ProjectRepository;
import com.nexus.api.project.domain.valueobject.ProjectKey;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ProjectAccessServiceTest {

    /** Pass-through caches: these unit tests are about the access rules, not caching (ADR-033). */
    private static com.nexus.api.shared.application.cache.Caches noCache() {
        return new com.nexus.api.shared.application.cache.Caches(
                new io.micrometer.core.instrument.simple.SimpleMeterRegistry(), (cache, key) -> { }, false);
    }


    @Mock
    private ProjectRepository projectRepository;

    @Mock
    private ProjectMemberRepository projectMemberRepository;

    @Mock
    private OrganizationAccessService organizationAccessService;

    @Test
    void returnsAnOrganizationWideProjectToAnyMemberOfItsOrganization() {
        UUID orgId = UUID.randomUUID();
        UUID projectId = UUID.randomUUID();
        UUID memberId = UUID.randomUUID();
        Project project = Project.create(orgId, "Nexus", ProjectKey.of("NEXUS"), null, ProjectVisibility.ORGANIZATION);

        when(projectRepository.findById(projectId)).thenReturn(Optional.of(project));
        when(organizationAccessService.isMember(orgId, memberId)).thenReturn(true);

        var service = new ProjectAccessService(projectRepository, projectMemberRepository, organizationAccessService, noCache());

        assertThat(service.getForMember(projectId, memberId)).isEqualTo(project);
    }

    @Test
    void rejectsWhenProjectDoesNotExist() {
        UUID projectId = UUID.randomUUID();
        when(projectRepository.findById(projectId)).thenReturn(Optional.empty());

        var service = new ProjectAccessService(projectRepository, projectMemberRepository, organizationAccessService, noCache());

        assertThatThrownBy(() -> service.getForMember(projectId, UUID.randomUUID()))
                .isInstanceOf(ProjectAccessDeniedException.class);
    }

    @Test
    void rejectsWithProjectSpecificExceptionWhenCallerBelongsToADifferentOrganization() {
        // The core cross-context check: caller has a valid identity and IS
        // a member of SOME organization - just not the one that owns this
        // project. OrganizationAccessService throws its own exception type;
        // ProjectAccessService must translate it, not leak it.
        UUID orgId = UUID.randomUUID();
        UUID projectId = UUID.randomUUID();
        UUID outsiderId = UUID.randomUUID();
        Project project = Project.create(orgId, "Nexus", ProjectKey.of("NEXUS"), null);

        when(projectRepository.findById(projectId)).thenReturn(Optional.of(project));
        when(organizationAccessService.isMember(orgId, outsiderId)).thenReturn(false);

        var service = new ProjectAccessService(projectRepository, projectMemberRepository, organizationAccessService, noCache());

        assertThatThrownBy(() -> service.getForMember(projectId, outsiderId))
                .isInstanceOf(ProjectAccessDeniedException.class);
    }

    // --- ADR-014: PRIVATE projects

    @Test
    void privateProjectIsVisibleToItsMembers() {
        Fixture f = privateProject();
        when(projectMemberRepository.existsByProjectIdAndUserId(f.project.id(), f.userId)).thenReturn(true);

        assertThat(service().getForMember(f.projectId, f.userId)).isEqualTo(f.project);
    }

    @Test
    void privateProjectIsVisibleToWhoeverMayManageProjects() {
        Fixture f = privateProject();
        when(organizationAccessService.hasPermission(f.orgId, f.userId, OrganizationPermission.PROJECT_MANAGE))
                .thenReturn(true);

        assertThat(service().getForMember(f.projectId, f.userId)).isEqualTo(f.project);
    }

    @Test
    void privateProjectIsTheSame404ForOtherOrganizationMembers() {
        Fixture f = privateProject();   // org member, not project member, no project.manage

        assertThatThrownBy(() -> service().getForMember(f.projectId, f.userId))
                .isInstanceOf(ProjectAccessDeniedException.class);
    }

    private record Fixture(UUID orgId, UUID projectId, UUID userId, Project project) {
    }

    private Fixture privateProject() {
        UUID orgId = UUID.randomUUID();
        UUID projectId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        Project project = Project.create(orgId, "Secret", ProjectKey.of("SEC"), null, ProjectVisibility.PRIVATE);
        when(projectRepository.findById(projectId)).thenReturn(Optional.of(project));
        when(organizationAccessService.isMember(orgId, userId)).thenReturn(true);
        return new Fixture(orgId, projectId, userId, project);
    }

    private ProjectAccessService service() {
        return new ProjectAccessService(projectRepository, projectMemberRepository, organizationAccessService, noCache());
    }
}
