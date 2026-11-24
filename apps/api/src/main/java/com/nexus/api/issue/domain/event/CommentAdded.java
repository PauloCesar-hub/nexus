package com.nexus.api.issue.domain.event;

import java.time.Instant;
import java.util.UUID;

public record CommentAdded(UUID issueId, UUID commentId, UUID authorId, Instant occurredAt) {
}
