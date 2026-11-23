package com.nexus.api.identity.interfaces.rest;

import com.nexus.api.identity.application.service.EmailAlreadyInUseException;
import com.nexus.api.identity.application.service.InvalidCredentialsException;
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
 * {@code @Order(HIGHEST_PRECEDENCE + 10)}: consulted after
 * {@code shared.interfaces.rest.FrameworkExceptionHandler} (framework
 * exceptions, whose causes would otherwise match our
 * {@code IllegalArgumentException} handler) and before the 500 catch-all in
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

    @ExceptionHandler(InvalidPasswordException.class)
    public ResponseEntity<Map<String, Object>> onInvalidPassword(InvalidPasswordException ex) {
        // Message is user-facing by contract (see the exception) - never contains the password.
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ProblemResponse.of(HttpStatus.BAD_REQUEST, "invalid_password", ex.getMessage()));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, Object>> onIllegalArgument(IllegalArgumentException ex) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ProblemResponse.of(HttpStatus.BAD_REQUEST, "invalid_request", ex.getMessage()));
    }
}
