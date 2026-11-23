package com.nexus.api.project.application.service;

/**
 * No active user with that email, or the user is not a member of the
 * project's organization (project membership requires organization
 * membership) -> 404 user_not_found. One answer for both on purpose.
 */
public class ProjectUserNotFoundException extends RuntimeException {

    public ProjectUserNotFoundException() {
        super("No active member of this organization with that email.");
    }
}
