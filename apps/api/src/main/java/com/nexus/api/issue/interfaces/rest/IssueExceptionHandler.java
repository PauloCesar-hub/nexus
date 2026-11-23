package com.nexus.api.issue.interfaces.rest;

import com.nexus.api.issue.application.service.IssueAccessDeniedException;
import com.nexus.api.issue.application.service.IssueVersionConflictException;
import com.nexus.api.project.application.service.ProjectAccessDeniedException;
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

@RestControllerAdvice(assignableTypes = IssueController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
public class IssueExceptionHandler {

    @ExceptionHandler(IssueAccessDeniedException.class)
    public ResponseEntity<Map<String, Object>> onIssueAccessDenied(IssueAccessDeniedException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ProblemResponse.of(HttpStatus.NOT_FOUND, "issue_not_found", "Issue not found."));
    }

    @ExceptionHandler(ProjectAccessDeniedException.class)
    public ResponseEntity<Map<String, Object>> onProjectAccessDenied(ProjectAccessDeniedException ex) {
        // Surfaces from CreateIssueService's up-front project access check.
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ProblemResponse.of(HttpStatus.NOT_FOUND, "project_not_found", "Project not found."));
    }

    @ExceptionHandler(IssueVersionConflictException.class)
    public ResponseEntity<Map<String, Object>> onVersionConflict(IssueVersionConflictException ex) {
        Map<String, Object> body = ProblemResponse.of(
                HttpStatus.CONFLICT, "version_conflict", "This issue was modified by someone else since you last read it.");
        body.put("currentVersion", ex.currentVersion());
        return ResponseEntity.status(HttpStatus.CONFLICT).body(body);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, Object>> onIllegalArgument(IllegalArgumentException ex) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ProblemResponse.of(HttpStatus.BAD_REQUEST, "invalid_request", ex.getMessage()));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, Object>> onValidationFailure(MethodArgumentNotValidException ex) {
        Map<String, String> fieldErrors = new LinkedHashMap<>();
        ex.getBindingResult().getFieldErrors().forEach(fe -> fieldErrors.put(fe.getField(), fe.getDefaultMessage()));

        Map<String, Object> body =
                ProblemResponse.of(HttpStatus.BAD_REQUEST, "validation_failed", "Request validation failed.");
        body.put("fieldErrors", fieldErrors);
        return ResponseEntity.badRequest().body(body);
    }
}
