package com.nexus.api.project.application.service;

import com.nexus.api.organization.application.event.MemberRemovedFromOrganization;
import com.nexus.api.project.domain.repository.ProjectMemberRepository;
import com.nexus.api.shared.application.event.IntegrationEvent;
import com.nexus.api.shared.application.event.IntegrationEventConsumer;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * When someone leaves (or is removed from) an organization, drop their
 * memberships in that organization's projects (ADR-014). Without this, being
 * re-added to the organization later would silently restore access to every
 * PRIVATE project they used to belong to.
 *
 * <p>Delivered by the outbox relay (ADR-025): at least once, possibly late.
 * Only memberships that existed at departure time are removed - if the person
 * re-joined and was re-added to a project before delivery, that new
 * membership stays. Idempotent: a second delivery deletes nothing.
 */
@Component
public class OrganizationDepartureListener implements IntegrationEventConsumer {

    private static final Logger log = LoggerFactory.getLogger(OrganizationDepartureListener.class);

    private final ProjectMemberRepository memberRepository;

    public OrganizationDepartureListener(ProjectMemberRepository memberRepository) {
        this.memberRepository = memberRepository;
    }

    @Override
    public Set<Class<? extends IntegrationEvent>> consumes() {
        return Set.of(MemberRemovedFromOrganization.class);
    }

    @Override
    public void consume(IntegrationEvent event, UUID eventId) {
        MemberRemovedFromOrganization departure = (MemberRemovedFromOrganization) event;
        int removed = memberRepository.deleteAllForUserInOrganization(departure.organizationId(), departure.userId(),
                departure.occurredAt());
        log.info("Removed {} project membership(s) of user {} after leaving organization {}",
                removed, departure.userId(), departure.organizationId());
    }
}
