package com.nexus.api.organization.application.service;

/** The user is already a member -> 409 already_member. */
public class AlreadyMemberException extends RuntimeException {

    public AlreadyMemberException() {
        super("That user is already a member of this organization.");
    }
}
