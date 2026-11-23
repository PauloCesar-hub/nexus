package com.nexus.api.identity.application.service;

/**
 * Raised for any login failure - unknown email, wrong password, or inactive
 * account. Deliberately a single exception type / single message for all
 * three cases: the login endpoint must not let a client distinguish
 * "no such user" from "wrong password" from "account disabled", or it
 * becomes a user-enumeration oracle.
 */
public class InvalidCredentialsException extends RuntimeException {

    public InvalidCredentialsException() {
        super("Invalid email or password");
    }
}
