package com.nexus.api.identity.interfaces.rest;

import com.nexus.api.identity.application.service.InvalidAccountTokenException;
import com.nexus.api.identity.application.service.InvalidCurrentPasswordException;
import com.nexus.api.identity.domain.valueobject.InvalidPasswordException;
import com.nexus.api.shared.interfaces.rest.ProblemResponse;
import java.util.Map;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Domain exceptions of {@link AccountController}; layer 2 of the error
 * handling (see {@code AuthExceptionHandler}). 409s ({@code sole_owner},
 * {@code email_already_verified}) are {@code StateConflictException}s mapped
 * globally.
 */
@RestControllerAdvice(assignableTypes = AccountController.class)
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class AccountExceptionHandler {

    @ExceptionHandler(InvalidAccountTokenException.class)
    public ResponseEntity<Map<String, Object>> onInvalidToken(InvalidAccountTokenException ex) {
        return ResponseEntity.badRequest()
                .body(ProblemResponse.of(HttpStatus.BAD_REQUEST, "invalid_token", "This link is invalid or has expired."));
    }

    @ExceptionHandler(InvalidCurrentPasswordException.class)
    public ResponseEntity<Map<String, Object>> onInvalidCurrentPassword(InvalidCurrentPasswordException ex) {
        return ResponseEntity.badRequest().body(ProblemResponse.of(HttpStatus.BAD_REQUEST, "invalid_current_password",
                "Current password is incorrect."));
    }

    @ExceptionHandler(InvalidPasswordException.class)
    public ResponseEntity<Map<String, Object>> onInvalidPassword(InvalidPasswordException ex) {
        // User-facing by contract (see the exception) - never contains the password.
        return ResponseEntity.badRequest()
                .body(ProblemResponse.of(HttpStatus.BAD_REQUEST, "invalid_password", ex.getMessage()));
    }
}
