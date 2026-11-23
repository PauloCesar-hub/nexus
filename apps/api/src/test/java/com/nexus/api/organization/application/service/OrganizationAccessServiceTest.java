package com.nexus.api.organization.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.nexus.api.organization.domain.model.Organization;
import com.nexus.api.organization.domain.repository.OrganizationMemberRepository;
import com.nexus.api.organization.domain.repository.OrganizationRepository;
import com.nexus.api.organization.domain.valueobject.Slug;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class OrganizationAccessServiceTest {

    @Mock
    private OrganizationRepository organizationRepository;

    @Mock
    private OrganizationMemberRepository organizationMemberRepository;

    @Test
    void returnsTheOrganizationWhenCallerIsAMember() {
        UUID orgId = UUID.randomUUID();
        UUID memberId = UUID.randomUUID();
        Organization organization = Organization.create("Acme", Slug.of("acme"));

        when(organizationRepository.findById(orgId)).thenReturn(Optional.of(organization));
        when(organizationMemberRepository.existsByOrganizationIdAndUserId(orgId, memberId)).thenReturn(true);

        var service = new OrganizationAccessService(organizationRepository, organizationMemberRepository);

        assertThat(service.getForMember(orgId, memberId)).isEqualTo(organization);
    }

    @Test
    void rejectsWhenOrganizationDoesNotExist() {
        UUID orgId = UUID.randomUUID();
        when(organizationRepository.findById(orgId)).thenReturn(Optional.empty());

        var service = new OrganizationAccessService(organizationRepository, organizationMemberRepository);

        assertThatThrownBy(() -> service.getForMember(orgId, UUID.randomUUID()))
                .isInstanceOf(OrganizationAccessDeniedException.class);
    }

    @Test
    void rejectsWithTheSameExceptionWhenOrgExistsButCallerIsNotAMember() {
        // This is the actual tenant-escape scenario: the org is real, the
        // caller's token is perfectly valid, they're just not in it.
        UUID orgId = UUID.randomUUID();
        UUID outsiderId = UUID.randomUUID();
        Organization organization = Organization.create("Acme", Slug.of("acme"));

        when(organizationRepository.findById(orgId)).thenReturn(Optional.of(organization));
        when(organizationMemberRepository.existsByOrganizationIdAndUserId(orgId, outsiderId)).thenReturn(false);

        var service = new OrganizationAccessService(organizationRepository, organizationMemberRepository);

        assertThatThrownBy(() -> service.getForMember(orgId, outsiderId))
                .isInstanceOf(OrganizationAccessDeniedException.class);
    }
}
