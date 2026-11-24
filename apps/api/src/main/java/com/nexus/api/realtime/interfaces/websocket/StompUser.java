package com.nexus.api.realtime.interfaces.websocket;

import java.security.Principal;
import java.time.Instant;
import java.util.UUID;

/**
 * The authenticated user of a STOMP session (ADR-031). {@link #getName()} is
 * the user id (Spring routes {@code /user/...} destinations by it). The access
 * token's expiry travels with the session: after it, nothing more is delivered.
 */
public record StompUser(UUID userId, Instant tokenExpiresAt) implements Principal {

    @Override
    public String getName() {
        return userId.toString();
    }

    public boolean expired(Instant now) {
        return !now.isBefore(tokenExpiresAt);
    }
}
