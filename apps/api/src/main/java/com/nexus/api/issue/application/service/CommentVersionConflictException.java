package com.nexus.api.issue.application.service;

/** -> 409 version_conflict with the comment's current version (ADR-002). */
public class CommentVersionConflictException extends RuntimeException {

    private final long currentVersion;

    public CommentVersionConflictException(long currentVersion) {
        super("This comment was changed since you last read it.");
        this.currentVersion = currentVersion;
    }

    public long currentVersion() {
        return currentVersion;
    }
}
