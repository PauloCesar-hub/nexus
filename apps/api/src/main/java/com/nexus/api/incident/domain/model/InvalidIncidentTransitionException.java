package com.nexus.api.incident.domain.model;

import java.util.List;
import java.util.Set;

/** 409 invalid_transition, with the current status and the legal moves (like issues, ADR-015). */
public class InvalidIncidentTransitionException extends RuntimeException {

    private final IncidentStatus current;
    private final List<String> allowed;

    public InvalidIncidentTransitionException(IncidentStatus current, Set<IncidentStatus> allowed) {
        super("An incident in status " + current + " cannot move there.");
        this.current = current;
        this.allowed = allowed.stream().map(Enum::name).sorted().toList();
    }

    public IncidentStatus current() {
        return current;
    }

    public List<String> allowed() {
        return allowed;
    }
}
