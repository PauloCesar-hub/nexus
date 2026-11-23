package com.nexus.api.shared.domain;

/**
 * Input from a client broke a domain rule (malformed email, blank title,
 * unknown status...). Mapped to {@code 400 invalid_request} by
 * {@code GlobalExceptionHandler}, which returns the message as-is - so the
 * message MUST be written for the end user and never contain internals
 * (ROADMAP 1.6).
 *
 * <p>Deliberately NOT a subclass of {@link IllegalArgumentException}:
 * <ul>
 *   <li>{@code IllegalArgumentException} thrown inside libraries, or from our
 *       own internal preconditions (a null id that no client can send), is a
 *       server bug and must stay a generic 500;</li>
 *   <li>Spring matches {@code @ExceptionHandler}s on an exception's cause, so
 *       a handler for a broad JDK type also catches framework exceptions that
 *       wrap it (the leak found in ROADMAP 1.2).</li>
 * </ul>
 *
 * <p>Rule of thumb: can a client trigger it by sending different input? Then
 * throw this. Otherwise it is a programming error - throw
 * {@code IllegalArgumentException} / {@code NullPointerException}.
 */
public class DomainValidationException extends RuntimeException {

    public DomainValidationException(String message) {
        super(message);
    }
}
