package com.nexus.api.organization.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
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

    /** Pass-through caches: these tests are about the access rules, not caching (ADR-034). */
    private static com.nexus.api.shared.application.cache.Caches noCache() {
        return new com.nexus.api.shared.application.cache.Caches(
                new io.micrometer.core.instrument.simple.SimpleMeterRegistry(), (cache, key) -> { }, false);
    }

    @Mock
    private com.nexus.api.shared.application.ratelimit.TenantRateLimit tenantRateLimit;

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
        when(organizationMemberRepository.permissionsOfMember(orgId, memberId)).thenReturn(Optional.of(java.util.Set.of("member.read")));

        var service = new OrganizationAccessService(organizationRepository, organizationMemberRepository, noCache(), tenantRateLimit);

        assertThat(service.getForMember(orgId, memberId)).isEqualTo(organization);
        verify(tenantRateLimit).charge(orgId);   // ADR-036: charged once access is granted
    }

    @Test
    void rejectsWhenOrganizationDoesNotExist() {
        UUID orgId = UUID.randomUUID();
        when(organizationRepository.findById(orgId)).thenReturn(Optional.empty());

        var service = new OrganizationAccessService(organizationRepository, organizationMemberRepository, noCache(), tenantRateLimit);

        assertThatThrownBy(() -> service.getForMember(orgId, UUID.randomUUID()))
                .isInstanceOf(OrganizationAccessDeniedException.class);
        verifyNoInteractions(tenantRateLimit);
    }

    @Test
    void rejectsWithTheSameExceptionWhenOrgExistsButCallerIsNotAMember() {
        // This is the actual tenant-escape scenario: the org is real, the
        // caller's token is perfectly valid, they're just not in it.
        UUID orgId = UUID.randomUUID();
        UUID outsiderId = UUID.randomUUID();
        Organization organization = Organization.create("Acme", Slug.of("acme"));

        when(organizationRepository.findById(orgId)).thenReturn(Optional.of(organization));
        when(organizationMemberRepository.permissionsOfMember(orgId, outsiderId)).thenReturn(Optional.empty());

        var service = new OrganizationAccessService(organizationRepository, organizationMemberRepository, noCache(), tenantRateLimit);

        assertThatThrownBy(() -> service.getForMember(orgId, outsiderId))
                .isInstanceOf(OrganizationAccessDeniedException.class);
        verifyNoInteractions(tenantRateLimit);   // a denied request never spends the tenant's budget
    }

    @Test
    void booleanChecksChargeTheTenantOnlyWhenTheAnswerIsYes() {
        UUID orgId = UUID.randomUUID();
        UUID memberId = UUID.randomUUID();
        UUID outsiderId = UUID.randomUUID();
        when(organizationMemberRepository.permissionsOfMember(orgId, memberId)).thenReturn(Optional.of(java.util.Set.of()));
        when(organizationMemberRepository.permissionsOfMember(orgId, outsiderId)).thenReturn(Optional.empty());
        var service = new OrganizationAccessService(organizationRepository, organizationMemberRepository, noCache(), tenantRateLimit);

        assertThat(service.isMember(orgId, outsiderId)).isFalse();
        verifyNoInteractions(tenantRateLimit);
        assertThat(service.isMember(orgId, memberId)).isTrue();
        verify(tenantRateLimit).charge(orgId);
    }
}
