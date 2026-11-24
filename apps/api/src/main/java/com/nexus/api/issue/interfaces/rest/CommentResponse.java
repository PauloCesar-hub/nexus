package com.nexus.api.issue.interfaces.rest;

import com.nexus.api.issue.application.query.CommentView;
import java.time.Instant;
import java.util.UUID;

/** {@code body} is plain text: render it escaped, never as HTML (ADR-016). */
public record CommentResponse(UUID id, UUID authorId, String authorName, String body, Instant createdAt,
                              Instant updatedAt, long version) {

    public static CommentResponse from(CommentView v) {
        return new CommentResponse(v.id(), v.authorId(), v.authorName(), v.body(), v.createdAt(), v.updatedAt(),
                v.version());
    }
}
