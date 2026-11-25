package com.nexus.api.incident.application.service;

import com.nexus.api.shared.domain.StateConflictException;

/** 409 alert_rule_limit_reached: at most {@value AlertRuleService#MAX_PER_PROJECT} per project, disabled included. */
public class AlertRuleLimitReachedException extends StateConflictException {

    public AlertRuleLimitReachedException() {
        super("alert_rule_limit_reached", "This project has reached the maximum of "
                + AlertRuleService.MAX_PER_PROJECT + " alert rules (disabled ones included).");
    }
}
