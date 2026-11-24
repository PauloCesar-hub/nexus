package com.nexus.api.issue.application.service;

import com.nexus.api.shared.security.ForbiddenException;

/** Can see the comment, may not change it (ADR-016) -> 403. */
public class CommentForbiddenException extends ForbiddenException {

    public CommentForbiddenException(String message) {
        super(message);
    }
}
