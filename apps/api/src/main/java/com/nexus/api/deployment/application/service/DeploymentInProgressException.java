package com.nexus.api.deployment.application.service;

import com.nexus.api.shared.domain.StateConflictException;

/** 409 deployment_in_progress: one deployment in flight per environment (ADR-039). */
public class DeploymentInProgressException extends StateConflictException {

    public DeploymentInProgressException() {
        super("deployment_in_progress", "Another deployment to this environment is in progress. "
                + "Wait for it to finish or cancel it.");
    }
}
