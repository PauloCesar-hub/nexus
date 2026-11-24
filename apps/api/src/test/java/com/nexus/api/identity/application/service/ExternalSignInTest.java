package com.nexus.api.identity.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** ADR-021: the sign-in mapping, including the race paths an integration test only hits by luck. */
@ExtendWith(MockitoExtension.class)
class ExternalSignInTest {

    private static final ExternalIdentityAssertion PERSON =
            new ExternalIdentityAssertion("https://idp", "sub-1", "p@example.com", true, "P");

    @Mock
    private ExternalIdentityProvisioning provisioning;

    @Test
    void aKnownActiveLinkSignsIn() {
        UUID user = UUID.randomUUID();
        when(provisioning.findLink("https://idp", "sub-1"))
                .thenReturn(Optional.of(new ExternalIdentityProvisioning.Link(user, true)));
        assertThat(new ExternalSignIn(provisioning).resolve(PERSON)).contains(user);
    }

    @Test
    void aDeactivatedLinkedUserIsRefusedAndNeverReprovisioned() {
        when(provisioning.findLink("https://idp", "sub-1"))
                .thenReturn(Optional.of(new ExternalIdentityProvisioning.Link(UUID.randomUUID(), false)));
        assertThat(new ExternalSignIn(provisioning).resolve(PERSON)).isEmpty();
    }

    @Test
    void aRefusalCausedByAConcurrentFirstSignInUsesTheWinnersLink() {
        // Our lookup saw no link; the winner committed user + link; our e-mail check then saw the address taken.
        UUID winner = UUID.randomUUID();
        when(provisioning.findLink("https://idp", "sub-1"))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(new ExternalIdentityProvisioning.Link(winner, true)));
        when(provisioning.provision(PERSON)).thenReturn(Optional.empty());

        assertThat(new ExternalSignIn(provisioning).resolve(PERSON)).contains(winner);
    }

    @Test
    void losingTheInsertRaceUsesTheWinnersLink() {
        UUID winner = UUID.randomUUID();
        when(provisioning.findLink("https://idp", "sub-1"))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(new ExternalIdentityProvisioning.Link(winner, true)));
        when(provisioning.provision(PERSON)).thenThrow(new EmailAlreadyInUseException("p@example.com"));

        assertThat(new ExternalSignIn(provisioning).resolve(PERSON)).contains(winner);
    }

    @Test
    void aGenuineRefusalStaysARefusal() {
        when(provisioning.findLink("https://idp", "sub-1")).thenReturn(Optional.empty());
        when(provisioning.provision(PERSON)).thenReturn(Optional.empty());
        assertThat(new ExternalSignIn(provisioning).resolve(PERSON)).isEmpty();
    }
}
