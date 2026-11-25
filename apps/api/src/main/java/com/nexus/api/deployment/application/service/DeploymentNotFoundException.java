package com.nexus.api.deployment.application.service;

/** 404 deployment_not_found; also when it belongs to another project. */
public class DeploymentNotFoundException extends RuntimeException {

    public DeploymentNotFoundException() {
        super("Deployment not found in this project.");
    }
}
