package com.nexus.api.shared.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class CurrentPrincipalHolderTest {

    @AfterEach
    void cleanup() {
        // Guard against one test's ThreadLocal leaking into the next when
        // tests share a thread (they typically don't under JUnit 5's
        // default per-method instantiation, but this costs nothing and
        // removes the doubt).
        CurrentPrincipalHolder.clear();
    }

    @Test
    void getIsEmptyByDefault() {
        assertThat(CurrentPrincipalHolder.get()).isEmpty();
    }

    @Test
    void requireThrowsWhenNothingIsSet() {
        assertThatThrownBy(CurrentPrincipalHolder::require).isInstanceOf(UnauthenticatedException.class);
    }

    @Test
    void setThenGetReturnsTheSamePrincipal() {
        AuthenticatedPrincipal principal = new AuthenticatedPrincipal(UUID.randomUUID(), "a@b.com", "A");

        CurrentPrincipalHolder.set(principal);

        assertThat(CurrentPrincipalHolder.get()).contains(principal);
        assertThat(CurrentPrincipalHolder.require()).isEqualTo(principal);
    }

    @Test
    void clearRemovesThePrincipal() {
        CurrentPrincipalHolder.set(new AuthenticatedPrincipal(UUID.randomUUID(), "a@b.com", "A"));

        CurrentPrincipalHolder.clear();

        assertThat(CurrentPrincipalHolder.get()).isEmpty();
    }
}
