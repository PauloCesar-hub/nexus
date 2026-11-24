package com.nexus.api.shared.domain;

/**
 * The request is valid but conflicts with the resource's current STATE (e.g.
 * writing into an archived project) -> 409 with a stable {@code code}, mapped
 * once in {@code GlobalExceptionHandler}. Contexts subclass it, so shared
 * never depends on a context.
 */
public class StateConflictException extends RuntimeException {

    private final String code;

    public StateConflictException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String code() {
        return code;
    }
}
