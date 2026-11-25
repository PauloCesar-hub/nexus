package com.nexus.api.deployment.domain.model;

import com.nexus.api.shared.domain.StateConflictException;

/** 409 environment_archived: restore it first (ADR-038). */
public class EnvironmentArchivedException extends StateConflictException {

    public EnvironmentArchivedException() {
        super("environment_archived", "This environment is archived. Restore it to change it.");
    }
}
