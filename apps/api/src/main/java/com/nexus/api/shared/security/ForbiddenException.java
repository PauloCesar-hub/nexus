package com.nexus.api.shared.security;

/**
 * The caller can SEE the resource but may not perform this action -> 403
 * (mapped once in {@code GlobalExceptionHandler}). Contrast with the 404 used
 * when the caller cannot see the resource at all (ADR-013, CLAUDE.md).
 * Each context subclasses it, so shared never depends on a context.
 */
public class ForbiddenException extends RuntimeException {

    public ForbiddenException(String message) {
        super(message);
    }
}
