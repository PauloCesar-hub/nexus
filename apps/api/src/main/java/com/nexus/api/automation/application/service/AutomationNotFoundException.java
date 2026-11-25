package com.nexus.api.automation.application.service;

/** 404 automation_not_found; also when it belongs to another project. */
public class AutomationNotFoundException extends RuntimeException {

    public AutomationNotFoundException() {
        super("Automation not found in this project.");
    }
}
