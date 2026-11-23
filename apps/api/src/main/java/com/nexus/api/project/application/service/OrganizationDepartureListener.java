package com.nexus.api.project.application.service;

import com.nexus.api.organization.application.event.MemberRemovedFromOrganization;
import com.nexus.api.project.domain.repository.ProjectMemberRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * When someone leaves (or is removed from) an organization, drop their
 * memberships in that organization's projects (ADR-014). Without this, being
 * re-added to the organization later would silently restore access to every
 * PRIVATE project they used to belong to.
 *
 * <p>AFTER_COMMIT + REQUIRES_NEW per ADR-008: the departure is final even if
 * this cleanup fails. While a stale row survives it grants nothing - every
 * project check requires organization membership first - and the gap closes
 * fully with the Phase 5 outbox.
 */
@Component
public class OrganizationDepartureListener {

    private static final Logger log = LoggerFactory.getLogger(OrganizationDepartureListener.class);

    private final ProjectMemberRepository memberRepository;

    public OrganizationDepartureListener(ProjectMemberRepository memberRepository) {
        this.memberRepository = memberRepository;
    }

    @TransactionalEventListener
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void on(MemberRemovedFromOrganization event) {
        int removed = memberRepository.deleteAllForUserInOrganization(event.organizationId(), event.userId());
        log.info("Removed {} project membership(s) of user {} after leaving organization {}",
                removed, event.userId(), event.organizationId());
    }
}
