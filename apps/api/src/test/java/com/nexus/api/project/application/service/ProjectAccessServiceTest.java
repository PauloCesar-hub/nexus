package com.nexus.api.project.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.nexus.api.organization.application.service.OrganizationAccessDeniedException;
import com.nexus.api.organization.application.service.OrganizationAccessService;
import com.nexus.api.organization.domain.model.Organization;
import com.nexus.api.organization.domain.valueobject.Slug;
import com.nexus.api.project.domain.model.Project;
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

    @Mock
    private ProjectRepository projectRepository;

    @Mock
    private OrganizationAccessService organizationAccessService;

    @Test
    void returnsProjectWhenCallerIsAMemberOfItsOrganization() {
        UUID orgId = UUID.randomUUID();
        UUID projectId = UUID.randomUUID();
        UUID memberId = UUID.randomUUID();
        Project project = Project.create(orgId, "Nexus", ProjectKey.of("NEXUS"), null);

        when(projectRepository.findById(projectId)).thenReturn(Optional.of(project));
        when(organizationAccessService.getForMember(orgId, memberId))
                .thenReturn(Organization.create("Acme", Slug.of("acme")));

        var service = new ProjectAccessService(projectRepository, organizationAccessService);

        assertThat(service.getForMember(projectId, memberId)).isEqualTo(project);
    }

    @Test
    void rejectsWhenProjectDoesNotExist() {
        UUID projectId = UUID.randomUUID();
        when(projectRepository.findById(projectId)).thenReturn(Optional.empty());

        var service = new ProjectAccessService(projectRepository, organizationAccessService);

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
        when(organizationAccessService.getForMember(orgId, outsiderId))
                .thenThrow(new OrganizationAccessDeniedException());

        var service = new ProjectAccessService(projectRepository, organizationAccessService);

        assertThatThrownBy(() -> service.getForMember(projectId, outsiderId))
                .isInstanceOf(ProjectAccessDeniedException.class);
    }
}
