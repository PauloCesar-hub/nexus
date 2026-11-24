package com.nexus.api.identity.application.service;

/** The caller's current password did not match (password change, deactivation). */
public class InvalidCurrentPasswordException extends RuntimeException {

    public InvalidCurrentPasswordException() {
        super("Current password is incorrect.");
    }
}
