package com.nexus.api.team.interfaces.rest;

import com.nexus.api.organization.application.service.OrganizationAccessDeniedException;
import com.nexus.api.shared.interfaces.rest.ProblemResponse;
import com.nexus.api.team.application.service.TeamNotFoundException;
import com.nexus.api.team.application.service.TeamSlugTakenException;
import com.nexus.api.team.application.service.TeamVersionConflictException;
import java.util.Map;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Domain exceptions of the team context (layer 2). 403 forbidden, 409
 * team_archived / team_member_limit_reached and 400 invalid_request are
 * mapped globally.
 */
@RestControllerAdvice(assignableTypes = TeamsController.class)
@Order(Ordered.HIGHEST_PRECEDENCE + 10) // after FrameworkExceptionHandler, see its Javadoc
public class TeamExceptionHandler {

    /** Same 404 whether the organization doesn't exist or the caller isn't in it (ADR-022). */
    @ExceptionHandler(OrganizationAccessDeniedException.class)
    public ResponseEntity<Map<String, Object>> onOrganizationAccessDenied(OrganizationAccessDeniedException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ProblemResponse.of(HttpStatus.NOT_FOUND,
                "organization_not_found", "Organization not found."));
    }

    @ExceptionHandler(TeamNotFoundException.class)
    public ResponseEntity<Map<String, Object>> onTeamNotFound(TeamNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ProblemResponse.of(HttpStatus.NOT_FOUND, "team_not_found", ex.getMessage()));
    }

    @ExceptionHandler(TeamSlugTakenException.class)
    public ResponseEntity<Map<String, Object>> onSlugTaken(TeamSlugTakenException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ProblemResponse.of(HttpStatus.CONFLICT, "team_slug_taken", ex.getMessage()));
    }

    @ExceptionHandler(TeamVersionConflictException.class)
    public ResponseEntity<Map<String, Object>> onVersionConflict(TeamVersionConflictException ex) {
        Map<String, Object> body = ProblemResponse.of(HttpStatus.CONFLICT, "version_conflict", ex.getMessage());
        ex.currentVersion().ifPresent(v -> body.put("currentVersion", v));
        return ResponseEntity.status(HttpStatus.CONFLICT).body(body);
    }
}
