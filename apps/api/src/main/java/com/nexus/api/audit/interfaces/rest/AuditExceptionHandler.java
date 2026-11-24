package com.nexus.api.audit.interfaces.rest;

import com.nexus.api.organization.application.service.OrganizationAccessDeniedException;
import com.nexus.api.shared.interfaces.rest.ProblemResponse;
import java.util.Map;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Layer 2 for the audit API: the same organization 404 body as every other org route (no tenant leak). */
@RestControllerAdvice(assignableTypes = AuditEventsController.class)
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class AuditExceptionHandler {

    @ExceptionHandler(OrganizationAccessDeniedException.class)
    public ResponseEntity<Map<String, Object>> onAccessDenied(OrganizationAccessDeniedException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ProblemResponse.of(HttpStatus.NOT_FOUND, "organization_not_found", "Organization not found."));
    }
}
