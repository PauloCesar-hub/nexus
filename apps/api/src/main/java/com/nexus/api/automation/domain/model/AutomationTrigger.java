package com.nexus.api.automation.domain.model;

/** What an automation reacts to (ADR-042), and the ONE action each allows. */
public enum AutomationTrigger {

    /** A deployment reached a terminal status. */
    DEPLOYMENT_FINISHED,

    /** An incident was opened (by a person, a rule or an automation). */
    INCIDENT_OPENED;

    /** The pairs whose target is unambiguous: a deployment's project, an opened incident. */
    public AutomationAction allowedAction() {
        return switch (this) {
            case DEPLOYMENT_FINISHED -> AutomationAction.OPEN_INCIDENT;
            case INCIDENT_OPENED -> AutomationAction.ADD_INCIDENT_NOTE;
        };
    }
}
