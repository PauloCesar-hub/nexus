package com.nexus.api.deployment.application.service;

import com.nexus.api.shared.security.ForbiddenException;

/** 403: can see the deployment, may not cancel it (neither its requester nor a project manager). */
public class DeploymentForbiddenException extends ForbiddenException {

    public DeploymentForbiddenException() {
        super("Only the person who requested this deployment or a project manager may cancel it.");
    }
}
