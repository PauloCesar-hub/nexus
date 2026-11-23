package com.nexus.api.identity.application.service;

/**
 * Raised when registration is attempted with an email already on file.
 *
 * <p>Note this is a conscious enumeration tradeoff: returning a distinct
 * "email already in use" response on register (vs. a generic error) does
 * let an attacker probe which emails are registered. This is the common,
 * accepted tradeoff for a register endpoint (the alternative - silently
 * "succeeding" and emailing the existing user - has its own UX and
 * complexity costs). The login endpoint below does NOT make this tradeoff:
 * see {@code InvalidCredentialsException}.
 */
public class EmailAlreadyInUseException extends RuntimeException {

    public EmailAlreadyInUseException(String email) {
        super("Email already in use: " + email);
    }
}
