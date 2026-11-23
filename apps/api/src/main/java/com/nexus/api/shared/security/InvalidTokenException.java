package com.nexus.api.shared.security;

/**
 * Thrown by a {@link TokenValidator} for any token that cannot be trusted
 * (malformed, expired, bad signature, unexpected claims). One type on
 * purpose: callers must not learn which check failed.
 */
public class InvalidTokenException extends RuntimeException {

    public InvalidTokenException(Throwable cause) {
        super("Invalid or expired token", cause);
    }
}
