package com.nexus.api.incident.interfaces.rest;

import com.nexus.api.incident.application.service.AlertRuleNotFoundException;
import com.nexus.api.incident.application.service.IncidentNotFoundException;
import com.nexus.api.incident.application.service.IncidentVersionConflictException;
import com.nexus.api.incident.domain.model.InvalidIncidentTransitionException;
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
 * Domain exceptions of the incident context (layer 2). 403 forbidden, 409
 * project_archived / alert_rule_limit_reached and 400 invalid_request
 * (including a foreign environmentId) are mapped globally.
 */
@RestControllerAdvice(assignableTypes = {IncidentsController.class, AlertRulesController.class,
        MetricSamplesController.class, AlertmanagerWebhookController.class,
        IncidentOverviewController.class, OrganizationIncidentsController.class})
@Order(Ordered.HIGHEST_PRECEDENCE + 10) // after FrameworkExceptionHandler, see its Javadoc
public class IncidentExceptionHandler {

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

    /** Authenticated, but no operations project: 503 so Alertmanager retries (ADR-047). */
    @ExceptionHandler(com.nexus.api.incident.application.service.AlertingNotConfiguredException.class)
    public ResponseEntity<Map<String, Object>> onAlertingNotConfigured(
            com.nexus.api.incident.application.service.AlertingNotConfiguredException ex) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(ProblemResponse.of(
                HttpStatus.SERVICE_UNAVAILABLE, "alerting_not_configured", ex.getMessage()));
    }

    @ExceptionHandler(IncidentNotFoundException.class)
    public ResponseEntity<Map<String, Object>> onIncidentNotFound(IncidentNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ProblemResponse.of(HttpStatus.NOT_FOUND, "incident_not_found", ex.getMessage()));
    }

    @ExceptionHandler(AlertRuleNotFoundException.class)
    public ResponseEntity<Map<String, Object>> onRuleNotFound(AlertRuleNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ProblemResponse.of(HttpStatus.NOT_FOUND, "alert_rule_not_found", ex.getMessage()));
    }

    @ExceptionHandler(IncidentVersionConflictException.class)
    public ResponseEntity<Map<String, Object>> onVersionConflict(IncidentVersionConflictException ex) {
        Map<String, Object> body = ProblemResponse.of(HttpStatus.CONFLICT, "version_conflict", ex.getMessage());
        body.put("currentVersion", ex.currentVersion());
        return ResponseEntity.status(HttpStatus.CONFLICT).body(body);
    }

    /** Tells the client where the incident CAN go (like issues, ADR-015). */
    @ExceptionHandler(InvalidIncidentTransitionException.class)
    public ResponseEntity<Map<String, Object>> onInvalidTransition(InvalidIncidentTransitionException ex) {
        Map<String, Object> body = ProblemResponse.of(HttpStatus.CONFLICT, "invalid_transition", ex.getMessage());
        body.put("currentStatus", ex.current().name());
        body.put("allowed", ex.allowed());
        return ResponseEntity.status(HttpStatus.CONFLICT).body(body);
    }
}
