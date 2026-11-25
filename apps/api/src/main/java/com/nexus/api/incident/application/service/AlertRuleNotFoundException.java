package com.nexus.api.incident.application.service;

/** 404 alert_rule_not_found; also when it belongs to another project. */
public class AlertRuleNotFoundException extends RuntimeException {

    public AlertRuleNotFoundException() {
        super("Alert rule not found in this project.");
    }
}
