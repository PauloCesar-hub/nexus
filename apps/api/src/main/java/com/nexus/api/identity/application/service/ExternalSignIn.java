package com.nexus.api.identity.application.service;

import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Maps a verified external identity to a local user id, provisioning it on
 * first sight (ADR-021). Empty = reject the request (401).
 *
 * <p>Deliberately NOT {@code @Transactional}: when two first requests of the
 * same person race, the loser's provisioning transaction fails on a unique
 * constraint and rolls back ON ITS OWN; catching that here, outside any
 * transaction, and re-reading the winner's link is safe (see CLAUDE.md on
 * catching across transactional beans).
 */
@Service
public class ExternalSignIn {

    private final ExternalIdentityProvisioning provisioning;

    public ExternalSignIn(ExternalIdentityProvisioning provisioning) {
        this.provisioning = provisioning;
    }

    public Optional<UUID> resolve(ExternalIdentityAssertion assertion) {
        Optional<ExternalIdentityProvisioning.Link> link = provisioning.findLink(assertion.issuer(), assertion.subject());
        if (link.isPresent()) {
            return activeUser(link.get());
        }
        try {
            Optional<UUID> provisioned = provisioning.provision(assertion);
            if (provisioned.isPresent()) {
                return provisioned;
            }
            // Refused - possibly because a concurrent first sign-in of the SAME person
            // committed between our link lookup and the e-mail check, making the address
            // look taken. Their link settles it; without one, the refusal stands.
            return relink(assertion);
        } catch (ExternalIdentityAlreadyLinkedException | EmailAlreadyInUseException lostTheRace) {
            return relink(assertion);
        }
    }

    private Optional<UUID> relink(ExternalIdentityAssertion assertion) {
        return provisioning.findLink(assertion.issuer(), assertion.subject()).flatMap(ExternalSignIn::activeUser);
    }

    private static Optional<UUID> activeUser(ExternalIdentityProvisioning.Link link) {
        return link.active() ? Optional.of(link.userId()) : Optional.empty();
    }
}
