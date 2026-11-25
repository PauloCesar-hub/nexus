package com.nexus.api.deployment.application.service;

/**
 * 409 environment_name_taken: names are unique per project, archived
 * environments included (restore it instead). Accepted tradeoff: it confirms
 * the name exists - to someone who can already list the project's environments.
 */
public class EnvironmentNameTakenException extends RuntimeException {

    public EnvironmentNameTakenException() {
        super("An environment with that name already exists in this project.");
    }
}
