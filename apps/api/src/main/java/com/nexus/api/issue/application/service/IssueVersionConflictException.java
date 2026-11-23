package com.nexus.api.issue.application.service;

/**
 * The expectedVersion in a status-change request no longer matches the row
 * (project brief, section 11: A and B both read version 5; A moves it to 6;
 * B's request, still carrying 5, lands here instead of overwriting A).
 */
public class IssueVersionConflictException extends RuntimeException {

    private final long currentVersion;

    public IssueVersionConflictException(long currentVersion) {
        super("This issue was modified by someone else since you last read it");
        this.currentVersion = currentVersion;
    }

    public long currentVersion() {
        return currentVersion;
    }
}
