package com.nexus.api.team.application.service;

import java.util.Optional;

/** 409 version_conflict; the current version when known (not when two updates raced between read and flush). */
public class TeamVersionConflictException extends RuntimeException {

    private final Long currentVersion;

    public TeamVersionConflictException(Long currentVersion) {
        super("This team was modified by someone else since you last read it.");
        this.currentVersion = currentVersion;
    }

    public Optional<Long> currentVersion() {
        return Optional.ofNullable(currentVersion);
    }
}
