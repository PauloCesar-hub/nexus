package com.nexus.api.issue.domain.model;

import java.util.List;
import java.util.Set;

/** -> 409 invalid_transition, with the current status and the legal targets (ADR-015). */
public class InvalidStatusTransitionException extends RuntimeException {

    private final IssueStatus current;
    private final List<String> allowed;

    public InvalidStatusTransitionException(IssueStatus current, Set<IssueStatus> allowed) {
        super("An issue in " + current + " cannot move there.");
        this.current = current;
        this.allowed = allowed.stream().map(Enum::name).toList();
    }

    public IssueStatus current() {
        return current;
    }

    public List<String> allowed() {
        return allowed;
    }
}
