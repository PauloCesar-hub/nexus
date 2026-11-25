package com.nexus.api.deployment.application.service;

import com.nexus.api.shared.domain.StateConflictException;

/** 409 deployment_finished: a finished deployment cannot be cancelled. */
public class DeploymentFinishedException extends StateConflictException {

    public DeploymentFinishedException() {
        super("deployment_finished", "This deployment has already finished.");
    }
}
