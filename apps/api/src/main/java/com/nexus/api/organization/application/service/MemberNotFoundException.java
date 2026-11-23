package com.nexus.api.organization.application.service;

/**
 * The target user is not a member of this organization -> 404 member_not_found.
 * Only reachable by callers who ARE members (tenant check runs first), so it
 * reveals nothing about other organizations.
 */
public class MemberNotFoundException extends RuntimeException {

    public MemberNotFoundException() {
        super("Member not found.");
    }
}
