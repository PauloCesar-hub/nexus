package com.nexus.api.identity.application.service;

/**
 * Any refresh failure - unknown, expired, revoked, reused, or the user was
 * deactivated: one exception, one 401 (ADR-020). Thrown by the controller
 * AFTER the refresh transaction committed, so a reuse revocation is kept.
 */
public class InvalidRefreshTokenException extends RuntimeException {

    public InvalidRefreshTokenException() {
        super("Refresh token is invalid or expired.");
    }
}
