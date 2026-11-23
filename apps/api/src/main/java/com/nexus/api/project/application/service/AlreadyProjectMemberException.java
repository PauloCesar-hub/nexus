package com.nexus.api.project.application.service;

/** The user is already a member of the project -> 409 already_project_member. */
public class AlreadyProjectMemberException extends RuntimeException {

    public AlreadyProjectMemberException() {
        super("That user is already a member of this project.");
    }
}
