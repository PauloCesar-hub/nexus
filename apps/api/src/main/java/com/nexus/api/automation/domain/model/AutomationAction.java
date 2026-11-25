package com.nexus.api.automation.domain.model;

import java.util.EnumSet;
import java.util.Set;

/**
 * What an automation does (ADR-042) - a CLOSED set. Each action declares the
 * triggers its effect can cause, so the trigger -> action graph can be proven
 * acyclic (AutomationGraphTest): no automation can, through any chain, fire itself.
 */
public enum AutomationAction {

    /** Opens an incident in the event's project (and environment). Causes INCIDENT_OPENED. */
    OPEN_INCIDENT,

    /** Adds a plain-text note to the incident the event names. Causes nothing. */
    ADD_INCIDENT_NOTE;

    public Set<AutomationTrigger> causes() {
        return switch (this) {
            case OPEN_INCIDENT -> EnumSet.of(AutomationTrigger.INCIDENT_OPENED);
            case ADD_INCIDENT_NOTE -> EnumSet.noneOf(AutomationTrigger.class);
        };
    }
}
