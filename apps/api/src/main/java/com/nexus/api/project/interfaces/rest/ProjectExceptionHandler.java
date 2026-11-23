package com.nexus.api.project.interfaces.rest;

import com.nexus.api.organization.application.service.OrganizationAccessDeniedException;
import com.nexus.api.project.application.service.AlreadyProjectMemberException;
import com.nexus.api.project.application.service.ProjectAccessDeniedException;
import com.nexus.api.project.application.service.ProjectKeyAlreadyInUseException;
import com.nexus.api.project.application.service.ProjectMemberNotFoundException;
import com.nexus.api.project.application.service.ProjectUserNotFoundException;
import com.nexus.api.shared.interfaces.rest.ProblemResponse;
import java.util.Map;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = {ProjectController.class, OrganizationProjectsController.class,
        ProjectSettingsController.class})
@Order(Ordered.HIGHEST_PRECEDENCE + 10) // after FrameworkExceptionHandler, see its Javadoc
public class ProjectExceptionHandler {

    @ExceptionHandler(ProjectKeyAlreadyInUseException.class)
    public ResponseEntity<Map<String, Object>> onKeyAlreadyInUse(ProjectKeyAlreadyInUseException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ProblemResponse.of(
                        HttpStatus.CONFLICT, "project_key_already_in_use", "That project key is already taken in this organization."));
    }

    @ExceptionHandler(ProjectAccessDeniedException.class)
    public ResponseEntity<Map<String, Object>> onProjectAccessDenied(ProjectAccessDeniedException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ProblemResponse.of(HttpStatus.NOT_FOUND, "project_not_found", "Project not found."));
    }

    @ExceptionHandler(OrganizationAccessDeniedException.class)
    public ResponseEntity<Map<String, Object>> onOrganizationAccessDenied(OrganizationAccessDeniedException ex) {
        // Surfaces from CreateProjectService's up-front org membership
        // check (project brief still gives us the choice of 403 or 404;
        // 404 uniformly, same reasoning as everywhere else this exception
        // appears).
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ProblemResponse.of(HttpStatus.NOT_FOUND, "organization_not_found", "Organization not found."));
    }

    @ExceptionHandler(AlreadyProjectMemberException.class)
    public ResponseEntity<Map<String, Object>> onAlreadyMember(AlreadyProjectMemberException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ProblemResponse.of(HttpStatus.CONFLICT, "already_project_member", ex.getMessage()));
    }

    @ExceptionHandler(ProjectMemberNotFoundException.class)
    public ResponseEntity<Map<String, Object>> onMemberNotFound(ProjectMemberNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ProblemResponse.of(HttpStatus.NOT_FOUND, "member_not_found", ex.getMessage()));
    }

    @ExceptionHandler(ProjectUserNotFoundException.class)
    public ResponseEntity<Map<String, Object>> onUserNotFound(ProjectUserNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ProblemResponse.of(HttpStatus.NOT_FOUND, "user_not_found", ex.getMessage()));
    }

    /** Two managers changing the same project at once: @Version rejects the second (ADR-014). */
    @ExceptionHandler(OptimisticLockingFailureException.class)
    public ResponseEntity<Map<String, Object>> onConcurrentUpdate(OptimisticLockingFailureException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ProblemResponse.of(HttpStatus.CONFLICT, "concurrent_update",
                        "The project was changed by someone else at the same time. Re-read and retry."));
    }
}
