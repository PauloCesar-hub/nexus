package com.nexus.api.issue.application.service;

import com.nexus.api.shared.domain.DomainValidationException;

/** The chosen assignee cannot see the project -> 400 invalid_assignee (ADR-015). */
public class InvalidAssigneeException extends DomainValidationException {

    public InvalidAssigneeException() {
        super("The assignee must be able to see this project.");
    }
}
