package com.nexus.api.organization.application.service;

import com.nexus.api.identity.application.query.UserDirectory;
import com.nexus.api.organization.application.command.CreateOrganizationCommand;
import com.nexus.api.organization.application.event.MemberJoinedOrganization;
import com.nexus.api.organization.application.event.OrganizationCreated;
import com.nexus.api.organization.domain.model.Organization;
import com.nexus.api.organization.domain.model.OrganizationMember;
import com.nexus.api.organization.domain.model.Role;
import com.nexus.api.organization.domain.repository.OrganizationMemberRepository;
import com.nexus.api.organization.domain.repository.OrganizationRepository;
import com.nexus.api.organization.domain.repository.RoleRepository;
import com.nexus.api.organization.domain.valueobject.Slug;
import com.nexus.api.shared.security.UnauthenticatedException;
import java.time.Instant;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Creates a new organization and, in the same transaction, makes the
 * creator its first member with the {@code OWNER} role. There is no
 * "create an org with nobody in it" state - that would be a tenant nobody
 * can ever access.
 */
@Service
public class CreateOrganizationService {

    private static final String OWNER_ROLE_NAME = "OWNER";

    private final OrganizationRepository organizationRepository;
    private final OrganizationMemberRepository organizationMemberRepository;
    private final RoleRepository roleRepository;
    private final ApplicationEventPublisher eventPublisher;
    private final UserDirectory userDirectory;

    public CreateOrganizationService(
            OrganizationRepository organizationRepository,
            OrganizationMemberRepository organizationMemberRepository,
            RoleRepository roleRepository,
            ApplicationEventPublisher eventPublisher,
            UserDirectory userDirectory) {
        this.organizationRepository = organizationRepository;
        this.organizationMemberRepository = organizationMemberRepository;
        this.roleRepository = roleRepository;
        this.eventPublisher = eventPublisher;
        this.userDirectory = userDirectory;
    }

    @Transactional
    public CreatedOrganization handle(CreateOrganizationCommand command) {
        Slug slug = Slug.of(command.slug());

        if (organizationRepository.existsBySlug(slug)) {
            throw new SlugAlreadyInUseException(slug.value());
        }

        if (!userDirectory.lockActiveUser(command.creatorUserId())) {
            throw new UnauthenticatedException();
        }

        Organization organization = Organization.create(command.name(), slug);
        Organization saved = organizationRepository.save(organization);

        Role ownerRole = roleRepository
                .findByName(OWNER_ROLE_NAME)
                .orElseThrow(() -> new IllegalStateException(
                        OWNER_ROLE_NAME + " role not seeded - check V2__seed_roles.sql ran"));

        OrganizationMember creatorMembership =
                OrganizationMember.join(saved.id(), command.creatorUserId(), ownerRole.id());
        organizationMemberRepository.save(creatorMembership);

        Instant now = Instant.now();
        eventPublisher.publishEvent(new OrganizationCreated(saved.id(), saved.name(), saved.slug().value(), now));
        eventPublisher.publishEvent(
                new MemberJoinedOrganization(saved.id(), command.creatorUserId(), ownerRole.id(), now));

        return new CreatedOrganization(saved.id(), saved.name(), saved.slug().value());
    }

    public record CreatedOrganization(UUID id, String name, String slug) {
    }
}
