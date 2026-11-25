package com.nexus.api.automation.application.service;

import com.nexus.api.shared.domain.StateConflictException;

/** 409 automation_limit_reached: at most {@value AutomationService#MAX_PER_PROJECT} per project, disabled included. */
public class AutomationLimitReachedException extends StateConflictException {

    public AutomationLimitReachedException() {
        super("automation_limit_reached", "This project has reached the maximum of "
                + AutomationService.MAX_PER_PROJECT + " automations (disabled ones included).");
    }
}
