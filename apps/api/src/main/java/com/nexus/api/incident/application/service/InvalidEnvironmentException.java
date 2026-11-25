package com.nexus.api.incident.application.service;

import com.nexus.api.shared.domain.DomainValidationException;

/** 400: the environment id does not name an environment of this project (no hint which part is wrong). */
public class InvalidEnvironmentException extends DomainValidationException {

    public InvalidEnvironmentException() {
        super("environmentId must be an environment of this project.");
    }
}
