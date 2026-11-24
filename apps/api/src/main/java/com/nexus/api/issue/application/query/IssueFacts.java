package com.nexus.api.issue.application.query;

import java.util.UUID;

/** Who an issue concerns - for system consumers that react to issue events (e.g. notifications, ADR-029). */
public record IssueFacts(UUID issueId, UUID projectId, UUID creatorId, UUID assigneeId) {
}
