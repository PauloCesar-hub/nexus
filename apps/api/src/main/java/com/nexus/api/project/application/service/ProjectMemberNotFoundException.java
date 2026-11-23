package com.nexus.api.project.application.service;

/** Target user is not a member of the project -> 404 member_not_found (caller can see the project). */
public class ProjectMemberNotFoundException extends RuntimeException {

    public ProjectMemberNotFoundException() {
        super("Member not found.");
    }
}
