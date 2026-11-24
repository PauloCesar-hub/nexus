package com.nexus.api.identity.application.service;

import java.time.Duration;

/**
 * The submitted e-mail had too many login attempts in the current window
 * (ADR-023). Identical for existing and unknown addresses; thrown even when
 * the password would have been right - otherwise the lock means nothing.
 */
public class TooManyLoginAttemptsException extends RuntimeException {

    private final Duration retryAfter;

    public TooManyLoginAttemptsException(Duration retryAfter) {
        super("Too many login attempts");
        this.retryAfter = retryAfter;
    }

    public Duration retryAfter() {
        return retryAfter;
    }
}
