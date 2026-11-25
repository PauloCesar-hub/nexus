package com.nexus.api.deployment.application.service;

import java.util.Optional;

/**
 * 409 version_conflict: the environment changed since the client read it.
 * Carries the current version when known (a stale request); not when two
 * updates raced between read and flush - the client re-reads either way.
 */
public class EnvironmentVersionConflictException extends RuntimeException {

    private final Long currentVersion;

    public EnvironmentVersionConflictException(Long currentVersion) {
        super("This environment was modified by someone else since you last read it.");
        this.currentVersion = currentVersion;
    }

    public Optional<Long> currentVersion() {
        return Optional.ofNullable(currentVersion);
    }
}
