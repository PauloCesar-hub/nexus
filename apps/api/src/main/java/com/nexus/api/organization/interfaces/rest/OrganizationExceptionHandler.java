package com.nexus.api.organization.interfaces.rest;

import com.nexus.api.organization.application.service.OrganizationAccessDeniedException;
import com.nexus.api.organization.application.service.SlugAlreadyInUseException;
import com.nexus.api.shared.interfaces.rest.ProblemResponse;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = OrganizationController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
public class OrganizationExceptionHandler {

    @ExceptionHandler(SlugAlreadyInUseException.class)
    public ResponseEntity<Map<String, Object>> onSlugAlreadyInUse(SlugAlreadyInUseException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ProblemResponse.of(HttpStatus.CONFLICT, "slug_already_in_use", "That slug is already taken."));
    }

    @ExceptionHandler(OrganizationAccessDeniedException.class)
    public ResponseEntity<Map<String, Object>> onAccessDenied(OrganizationAccessDeniedException ex) {
        // 404, not 403, on purpose - see the exception's own Javadoc.
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ProblemResponse.of(HttpStatus.NOT_FOUND, "organization_not_found", "Organization not found."));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, Object>> onIllegalArgument(IllegalArgumentException ex) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ProblemResponse.of(HttpStatus.BAD_REQUEST, "invalid_request", ex.getMessage()));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, Object>> onValidationFailure(MethodArgumentNotValidException ex) {
        Map<String, String> fieldErrors = new LinkedHashMap<>();
        ex.getBindingResult()
                .getFieldErrors()
                .forEach(fe -> fieldErrors.put(fe.getField(), fe.getDefaultMessage()));

        Map<String, Object> body =
                ProblemResponse.of(HttpStatus.BAD_REQUEST, "validation_failed", "Request validation failed.");
        body.put("fieldErrors", fieldErrors);
        return ResponseEntity.badRequest().body(body);
    }
}
