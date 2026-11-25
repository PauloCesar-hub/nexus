package com.nexus.api.deployment.application.service;

/** 404 environment_not_found; also when it belongs to another project (no cross-project probing). */
public class EnvironmentNotFoundException extends RuntimeException {

    public EnvironmentNotFoundException() {
        super("Environment not found in this project.");
    }
}
