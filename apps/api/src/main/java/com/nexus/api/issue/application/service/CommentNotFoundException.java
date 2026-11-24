package com.nexus.api.issue.application.service;

/** 404 comment_not_found (the caller can see the issue, so nothing leaks). */
public class CommentNotFoundException extends RuntimeException {

    public CommentNotFoundException() {
        super("Comment not found.");
    }
}
