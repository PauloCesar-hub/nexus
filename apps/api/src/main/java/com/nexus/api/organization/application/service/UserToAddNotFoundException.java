package com.nexus.api.organization.application.service;

/**
 * No active user has that email -> 404 user_not_found. Tells someone holding
 * member.manage whether an email is registered: accepted tradeoff (ADR-013),
 * same as register's 409; rate limiting is ROADMAP Phase 7.
 */
public class UserToAddNotFoundException extends RuntimeException {

    public UserToAddNotFoundException() {
        super("No active user with that email.");
    }
}
