package com.nexus.api.issue.application.query;

import java.time.Instant;
import java.util.UUID;

public record CommentView(UUID id, UUID authorId, String authorName, String body, Instant createdAt,
                          Instant updatedAt, long version) {
}
