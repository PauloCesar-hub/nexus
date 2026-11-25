package com.nexus.api.incident.application.service;

/** 409 version_conflict with the current version: someone else changed the incident first. */
public class IncidentVersionConflictException extends RuntimeException {

    private final long currentVersion;

    public IncidentVersionConflictException(long currentVersion) {
        super("This incident was changed by someone else since you last read it.");
        this.currentVersion = currentVersion;
    }

    public long currentVersion() {
        return currentVersion;
    }
}
