package com.nexus.api.identity.domain.valueobject;

/**
 * A password offered at REGISTRATION does not meet the policy in
 * {@link PlainPassword} (ADR-007). The message is written for the end user
 * and is safe to return as-is: it never contains the password itself.
 */
public class InvalidPasswordException extends RuntimeException {

    public InvalidPasswordException(String reason) {
        super(reason);
    }
}
