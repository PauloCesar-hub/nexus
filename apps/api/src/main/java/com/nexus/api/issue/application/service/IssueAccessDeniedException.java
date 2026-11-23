package com.nexus.api.issue.application.service;

/**
 * One exception, one 404, whether the issue doesn't exist or the caller is
 * outside the Issue -> Project -> Organization chain that owns it.
 */
public class IssueAccessDeniedException extends RuntimeException {

    public IssueAccessDeniedException() {
        super("Issue not found or not accessible");
    }
}
