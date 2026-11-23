package com.nexus.api.identity.application.service;

public class InvalidTokenException extends RuntimeException {

    public InvalidTokenException(Throwable cause) {
        super("Invalid or expired token", cause);
    }
}
