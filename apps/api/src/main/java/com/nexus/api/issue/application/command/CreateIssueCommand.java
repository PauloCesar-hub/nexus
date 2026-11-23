package com.nexus.api.issue.application.command;

import java.util.UUID;

public record CreateIssueCommand(UUID projectId, String title, String description, String priority, UUID creatorUserId) {
}
