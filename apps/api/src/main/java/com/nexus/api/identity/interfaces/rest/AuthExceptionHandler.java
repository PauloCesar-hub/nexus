package com.nexus.api.identity.interfaces.rest;

import com.nexus.api.identity.application.service.EmailAlreadyInUseException;
import com.nexus.api.identity.application.service.InvalidCredentialsException;
import com.nexus.api.identity.application.service.InvalidRefreshTokenException;
import com.nexus.api.identity.application.service.TooManyLoginAttemptsException;
import com.nexus.api.identity.domain.valueobject.InvalidPasswordException;
import com.nexus.api.shared.interfaces.rest.ProblemResponse;
import java.util.Map;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * {@code @Order(HIGHEST_PRECEDENCE + 10)}: consulted after
 * {@code shared.interfaces.rest.FrameworkExceptionHandler} (framework
 * exceptions) and before {@code GlobalExceptionHandler} (domain validation
 * 400s and the 500 catch-all). Never add a handler for a broad JDK type such
 * as {@code IllegalArgumentException} here: it also matches library errors
 * and exception causes (ROADMAP 1.2/1.6) - and before the 500 catch-all in
 * {@code GlobalExceptionHandler}. Without explicit orders, which matching
 * {@code @RestControllerAdvice} wins is undefined.
 */
@RestControllerAdvice(assignableTypes = AuthController.class)
@Order(Ordered.HIGHEST_PRECEDENCE + 10) // after FrameworkExceptionHandler, see its Javadoc
public class AuthExceptionHandler {

    @ExceptionHandler(EmailAlreadyInUseException.class)
    public ResponseEntity<Map<String, Object>> onEmailAlreadyInUse(EmailAlreadyInUseException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ProblemResponse.of(HttpStatus.CONFLICT, "email_already_in_use", "That email is already registered."));
    }

    @ExceptionHandler(InvalidCredentialsException.class)
    public ResponseEntity<Map<String, Object>> onInvalidCredentials(InvalidCredentialsException ex) {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(ProblemResponse.of(HttpStatus.UNAUTHORIZED, "invalid_credentials", "Invalid email or password."));
    }

    /** Per-account throttle (ADR-023): same answer whether or not the e-mail has an account. */
    @ExceptionHandler(TooManyLoginAttemptsException.class)
    public ResponseEntity<Map<String, Object>> onTooManyLoginAttempts(TooManyLoginAttemptsException ex) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, Long.toString(Math.max(ex.retryAfter().toSeconds(), 1)))
                .body(ProblemResponse.of(HttpStatus.TOO_MANY_REQUESTS, "too_many_attempts",
                        "Too many login attempts for this account. Try again later or reset your password."));
    }

    @ExceptionHandler(InvalidRefreshTokenException.class)
    public ResponseEntity<Map<String, Object>> onInvalidRefreshToken(InvalidRefreshTokenException ex) {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(ProblemResponse.of(HttpStatus.UNAUTHORIZED,
                "invalid_refresh_token", "Refresh token is invalid or expired. Log in again."));
    }

    @ExceptionHandler(InvalidPasswordException.class)
    public ResponseEntity<Map<String, Object>> onInvalidPassword(InvalidPasswordException ex) {
        // Message is user-facing by contract (see the exception) - never contains the password.
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ProblemResponse.of(HttpStatus.BAD_REQUEST, "invalid_password", ex.getMessage()));
    }
}
