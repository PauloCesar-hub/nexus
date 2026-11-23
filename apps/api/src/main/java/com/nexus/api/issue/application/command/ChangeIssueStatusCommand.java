package com.nexus.api.issue.application.command;

import java.util.UUID;

/**
 * {@code expectedVersion} is the version the caller last READ - not
 * necessarily the current one. That gap is what the service detects.
 */
public record ChangeIssueStatusCommand(UUID issueId, String newStatus, long expectedVersion, UUID requestingUserId) {
}
