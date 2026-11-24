package com.nexus.api.organization.application.service;

import com.nexus.api.organization.application.event.MemberJoinedOrganization;
import com.nexus.api.organization.application.event.OrganizationCreated;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.nexus.api.identity.application.query.UserDirectory;
import com.nexus.api.organization.application.command.CreateOrganizationCommand;
import com.nexus.api.organization.domain.model.Organization;
import com.nexus.api.organization.domain.model.OrganizationMember;
import com.nexus.api.organization.domain.model.Role;
import com.nexus.api.organization.domain.repository.OrganizationMemberRepository;
import com.nexus.api.organization.domain.repository.OrganizationRepository;
import com.nexus.api.organization.domain.repository.RoleRepository;
import com.nexus.api.organization.domain.valueobject.Slug;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

@ExtendWith(MockitoExtension.class)
class CreateOrganizationServiceTest {

    @Mock
    private OrganizationRepository organizationRepository;

    @Mock
    private OrganizationMemberRepository organizationMemberRepository;

    @Mock
    private RoleRepository roleRepository;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    @Mock
    private UserDirectory userDirectory;

    @Test
    void createsOrganizationAndJoinsCreatorAsOwner() throws Exception {
        UUID creatorId = UUID.randomUUID();
        when(userDirectory.lockActiveUser(creatorId)).thenReturn(true);
        Role ownerRole = roleWithId(UUID.randomUUID(), "OWNER");

        when(organizationRepository.existsBySlug(Slug.of("acme"))).thenReturn(false);
        when(organizationRepository.save(any(Organization.class))).thenAnswer(inv -> inv.getArgument(0));
        when(roleRepository.findByName("OWNER")).thenReturn(Optional.of(ownerRole));
        when(organizationMemberRepository.save(any(OrganizationMember.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        var service = new CreateOrganizationService(
                organizationRepository, organizationMemberRepository, roleRepository, eventPublisher, userDirectory);

        var result = service.handle(new CreateOrganizationCommand("Acme Corp", "acme", creatorId));

        assertThat(result.name()).isEqualTo("Acme Corp");
        assertThat(result.slug()).isEqualTo("acme");
        verify(organizationMemberRepository).save(any(OrganizationMember.class));
        verify(eventPublisher).publishEvent(any(OrganizationCreated.class));
        verify(eventPublisher).publishEvent(any(MemberJoinedOrganization.class));
    }

    @Test
    void rejectsDuplicateSlug() {
        when(organizationRepository.existsBySlug(Slug.of("acme"))).thenReturn(true);

        var service = new CreateOrganizationService(
                organizationRepository, organizationMemberRepository, roleRepository, eventPublisher, userDirectory);

        assertThatThrownBy(() ->
                        service.handle(new CreateOrganizationCommand("Acme Corp", "acme", UUID.randomUUID())))
                .isInstanceOf(SlugAlreadyInUseException.class);
    }

    @Test
    void failsFastIfOwnerRoleWasNeverSeeded() {
        when(userDirectory.lockActiveUser(any())).thenReturn(true);
        when(organizationRepository.existsBySlug(Slug.of("acme"))).thenReturn(false);
        when(organizationRepository.save(any(Organization.class))).thenAnswer(inv -> inv.getArgument(0));
        when(roleRepository.findByName("OWNER")).thenReturn(Optional.empty());

        var service = new CreateOrganizationService(
                organizationRepository, organizationMemberRepository, roleRepository, eventPublisher, userDirectory);

        assertThatThrownBy(() ->
                        service.handle(new CreateOrganizationCommand("Acme Corp", "acme", UUID.randomUUID())))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("V2__seed_roles.sql");
    }

    /**
     * {@code Role} has no public factory (it's seed-data-only, see its own
     * Javadoc) - reflection is the pragmatic way to build one for this test
     * double rather than adding a test-only constructor to production code.
     */
    private static Role roleWithId(UUID id, String name) throws Exception {
        Constructor<Role> constructor = Role.class.getDeclaredConstructor();
        constructor.setAccessible(true);
        Role role = constructor.newInstance();
        setField(role, "id", id);
        setField(role, "name", name);
        return role;
    }

    private static void setField(Object target, String fieldName, Object value) throws Exception {
        Field field = Role.class.getDeclaredField(fieldName);
        field.setAccessible(true);
        field.set(target, value);
    }
}
