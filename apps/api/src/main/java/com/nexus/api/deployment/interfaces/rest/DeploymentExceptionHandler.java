package com.nexus.api.deployment.interfaces.rest;

import com.nexus.api.deployment.application.service.DeploymentNotFoundException;
import com.nexus.api.deployment.application.service.EnvironmentNameTakenException;
import com.nexus.api.deployment.application.service.EnvironmentNotFoundException;
import com.nexus.api.deployment.application.service.EnvironmentVersionConflictException;
import com.nexus.api.organization.application.service.OrganizationAccessDeniedException;
import com.nexus.api.project.application.service.ProjectAccessDeniedException;
import com.nexus.api.shared.interfaces.rest.ProblemResponse;
import java.util.Map;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Domain exceptions of the deployment context (layer 2). 403 forbidden, 409
 * project_archived / environment_archived / environment_limit_reached /
 * deployment_in_progress / deployment_finished and 400
 * invalid_request are mapped globally.
 */
@RestControllerAdvice(assignableTypes = {EnvironmentsController.class, DeploymentsController.class,
        DeploymentOverviewController.class})
@Order(Ordered.HIGHEST_PRECEDENCE + 10) // after FrameworkExceptionHandler, see its Javadoc
public class DeploymentExceptionHandler {

    /** Same 404 whether the organization doesn't exist or the caller isn't in it (ADR-022). */
    @ExceptionHandler(OrganizationAccessDeniedException.class)
    public ResponseEntity<Map<String, Object>> onOrganizationAccessDenied(OrganizationAccessDeniedException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ProblemResponse.of(HttpStatus.NOT_FOUND,
                "organization_not_found", "Organization not found."));
    }

    /** Same 404 whether the project doesn't exist or the caller can't see it (ADR-014). */
    @ExceptionHandler(ProjectAccessDeniedException.class)
    public ResponseEntity<Map<String, Object>> onProjectAccessDenied(ProjectAccessDeniedException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ProblemResponse.of(HttpStatus.NOT_FOUND, "project_not_found", "Project not found."));
    }

    @ExceptionHandler(EnvironmentNotFoundException.class)
    public ResponseEntity<Map<String, Object>> onNotFound(EnvironmentNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ProblemResponse.of(HttpStatus.NOT_FOUND, "environment_not_found", ex.getMessage()));
    }

    @ExceptionHandler(DeploymentNotFoundException.class)
    public ResponseEntity<Map<String, Object>> onDeploymentNotFound(DeploymentNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ProblemResponse.of(HttpStatus.NOT_FOUND, "deployment_not_found", ex.getMessage()));
    }

    @ExceptionHandler(EnvironmentNameTakenException.class)
    public ResponseEntity<Map<String, Object>> onNameTaken(EnvironmentNameTakenException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ProblemResponse.of(HttpStatus.CONFLICT, "environment_name_taken", ex.getMessage()));
    }

    @ExceptionHandler(EnvironmentVersionConflictException.class)
    public ResponseEntity<Map<String, Object>> onVersionConflict(EnvironmentVersionConflictException ex) {
        Map<String, Object> body = ProblemResponse.of(HttpStatus.CONFLICT, "version_conflict", ex.getMessage());
        ex.currentVersion().ifPresent(v -> body.put("currentVersion", v));
        return ResponseEntity.status(HttpStatus.CONFLICT).body(body);
    }
}
