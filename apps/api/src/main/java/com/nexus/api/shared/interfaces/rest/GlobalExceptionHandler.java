package com.nexus.api.shared.interfaces.rest;

import com.nexus.api.shared.application.ratelimit.RateLimitExceededException;
import com.nexus.api.shared.security.TooManyRequests;
import org.springframework.http.HttpHeaders;
import com.nexus.api.shared.application.pagination.InvalidCursorException;
import com.nexus.api.shared.domain.DomainValidationException;
import com.nexus.api.shared.domain.StateConflictException;
import com.nexus.api.shared.infrastructure.persistence.DatabaseFailures;
import com.nexus.api.shared.security.ForbiddenException;
import com.nexus.api.shared.security.UnauthenticatedException;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Handles exceptions that can surface from ANY controller, in any bounded
 * context - as opposed to module-specific advice like
 * {@code identity.interfaces.rest.AuthExceptionHandler}, which is scoped to
 * {@code AuthController} only.
 *
 * <p>{@code @Order(LOWEST_PRECEDENCE)}: this is the catch-all, checked after
 * every module-specific advice has had a chance to handle the exception
 * more precisely.
 */
@RestControllerAdvice
@Order(Ordered.LOWEST_PRECEDENCE)
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(UnauthenticatedException.class)
    public ResponseEntity<Map<String, Object>> onUnauthenticated(UnauthenticatedException ex) {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(ProblemResponse.of(HttpStatus.UNAUTHORIZED, "unauthenticated", "Authentication required."));
    }

    /**
     * Client input broke a domain rule. The message is user-facing by contract
     * (see {@link DomainValidationException}). Module advices may still map a
     * more specific subclass first (e.g. {@code invalid_password}).
     */
    /** Can see it, may not do it (ADR-013). The message names the missing permission only. */
    @ExceptionHandler(ForbiddenException.class)
    public ResponseEntity<Map<String, Object>> onForbidden(ForbiddenException ex) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(ProblemResponse.of(HttpStatus.FORBIDDEN, "forbidden", ex.getMessage()));
    }

    @ExceptionHandler(StateConflictException.class)
    public ResponseEntity<Map<String, Object>> onStateConflict(StateConflictException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ProblemResponse.of(HttpStatus.CONFLICT, ex.code(), ex.getMessage()));
    }

    /** Per-tenant budget exhausted (ADR-036). Same body and header as the filters. */
    @ExceptionHandler(RateLimitExceededException.class)
    public ResponseEntity<Map<String, Object>> onRateLimited(RateLimitExceededException ex) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, TooManyRequests.retryAfterSeconds(ex.retryAfter()))
                .body(ProblemResponse.of(HttpStatus.TOO_MANY_REQUESTS, "rate_limited", "Too many requests. Try again later."));
    }

    @ExceptionHandler(InvalidCursorException.class)
    public ResponseEntity<Map<String, Object>> onInvalidCursor(InvalidCursorException ex) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ProblemResponse.of(HttpStatus.BAD_REQUEST, "invalid_cursor", ex.getMessage()));
    }

    @ExceptionHandler(DomainValidationException.class)
    public ResponseEntity<Map<String, Object>> onDomainValidation(DomainValidationException ex) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ProblemResponse.of(HttpStatus.BAD_REQUEST, "invalid_request", ex.getMessage()));
    }

    @ExceptionHandler({DataAccessResourceFailureException.class, CannotCreateTransactionException.class})
    public ResponseEntity<Map<String, Object>> onDatabaseUnavailable(Exception ex) {
        log.warn("Database unavailable: {}", ex.getClass().getSimpleName());
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(ProblemResponse.of(HttpStatus.SERVICE_UNAVAILABLE, "database_unavailable",
                        "Service temporarily unavailable."));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> onUnexpected(Exception ex) {
        // A transient database failure that the framework did not translate (Hibernate: a full
        // disk is a JpaSystemException) is still a 503, not a bug (ADR-066).
        if (DatabaseFailures.isUnavailable(ex)) {
            return onDatabaseUnavailable(ex);
        }
        // Never leak the exception message/stack trace to the caller - log
        // it server-side (with trace_id already in the log pattern, see
        // application.yml) and return a generic body.
        log.error("Unhandled exception", ex);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ProblemResponse.of(HttpStatus.INTERNAL_SERVER_ERROR, "internal_error", "Something went wrong."));
    }
}
