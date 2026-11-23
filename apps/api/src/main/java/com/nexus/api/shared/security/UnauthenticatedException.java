package com.nexus.api.shared.security;

/**
 * Thrown by {@code CurrentPrincipalHolder.require()} when a caller with no
 * (or no valid) token attempts to reach a resource that requires one.
 * Mapped to {@code 401} by {@code shared.interfaces.rest.GlobalExceptionHandler}.
 */
public class UnauthenticatedException extends RuntimeException {

    public UnauthenticatedException() {
        super("Authentication required");
    }
}
