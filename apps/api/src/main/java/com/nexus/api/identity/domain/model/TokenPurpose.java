package com.nexus.api.identity.domain.model;

import java.time.Duration;

/** What an account token is for, and how long it lives (ADR-019). Names match chk_user_tokens_purpose. */
public enum TokenPurpose {
    EMAIL_VERIFICATION(Duration.ofHours(24)),
    PASSWORD_RESET(Duration.ofMinutes(30));

    private final Duration lifetime;

    TokenPurpose(Duration lifetime) {
        this.lifetime = lifetime;
    }

    public Duration lifetime() {
        return lifetime;
    }
}
