package com.nexus.api.automation.interfaces.rest;

import com.nexus.api.automation.application.service.AutomationNotFoundException;
import com.nexus.api.project.application.service.ProjectAccessDeniedException;
import com.nexus.api.shared.interfaces.rest.ProblemResponse;
import java.util.Map;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Domain exceptions of the automation context (layer 2); 403/409/400 are mapped globally. */
@RestControllerAdvice(assignableTypes = AutomationsController.class)
@Order(Ordered.HIGHEST_PRECEDENCE + 10) // after FrameworkExceptionHandler, see its Javadoc
public class AutomationExceptionHandler {

    /** Same 404 whether the project doesn't exist or the caller can't see it (ADR-014). */
    @ExceptionHandler(ProjectAccessDeniedException.class)
    public ResponseEntity<Map<String, Object>> onProjectAccessDenied(ProjectAccessDeniedException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ProblemResponse.of(HttpStatus.NOT_FOUND, "project_not_found", "Project not found."));
    }

    @ExceptionHandler(AutomationNotFoundException.class)
    public ResponseEntity<Map<String, Object>> onNotFound(AutomationNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ProblemResponse.of(HttpStatus.NOT_FOUND, "automation_not_found", ex.getMessage()));
    }
}
