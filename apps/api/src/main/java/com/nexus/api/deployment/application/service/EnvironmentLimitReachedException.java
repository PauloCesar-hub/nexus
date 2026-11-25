package com.nexus.api.deployment.application.service;

import com.nexus.api.shared.domain.StateConflictException;

/** 409 environment_limit_reached (ADR-038): at most {@value EnvironmentService#MAX_PER_PROJECT} per project. */
public class EnvironmentLimitReachedException extends StateConflictException {

    public EnvironmentLimitReachedException() {
        super("environment_limit_reached", "This project has reached the maximum of "
                + EnvironmentService.MAX_PER_PROJECT + " environments (archived ones included).");
    }
}
