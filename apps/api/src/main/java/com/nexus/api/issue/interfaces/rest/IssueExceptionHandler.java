package com.nexus.api.issue.interfaces.rest;

import com.nexus.api.issue.application.service.CommentNotFoundException;
import com.nexus.api.issue.application.service.CommentVersionConflictException;
import com.nexus.api.issue.application.service.InvalidAssigneeException;
import com.nexus.api.issue.application.service.IssueAccessDeniedException;
import com.nexus.api.issue.application.service.IssueVersionConflictException;
import com.nexus.api.issue.application.service.LabelNameTakenException;
import com.nexus.api.issue.application.service.LabelNotFoundException;
import com.nexus.api.issue.domain.model.InvalidStatusTransitionException;
import com.nexus.api.organization.application.service.OrganizationAccessDeniedException;
import com.nexus.api.project.application.service.ProjectAccessDeniedException;
import com.nexus.api.shared.interfaces.rest.ProblemResponse;
import java.util.Map;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = {IssueController.class, ProjectIssuesController.class,
        IssueCommentsController.class, LabelsController.class, IssueByKeyController.class,
        IssueOverviewController.class, IssueImportController.class})
@Order(Ordered.HIGHEST_PRECEDENCE + 10) // after FrameworkExceptionHandler, see its Javadoc
public class IssueExceptionHandler {

    /** Same 404 whether the organization doesn't exist or the caller isn't in it (ADR-022). */
    @ExceptionHandler(OrganizationAccessDeniedException.class)
    public ResponseEntity<Map<String, Object>> onOrganizationAccessDenied(OrganizationAccessDeniedException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ProblemResponse.of(HttpStatus.NOT_FOUND,
                "organization_not_found", "Organization not found."));
    }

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

    /** ADR-015: tells the client where the issue CAN go, so a UI can offer only legal moves. */
    @ExceptionHandler(InvalidStatusTransitionException.class)
    public ResponseEntity<Map<String, Object>> onInvalidTransition(InvalidStatusTransitionException ex) {
        Map<String, Object> body = ProblemResponse.of(HttpStatus.CONFLICT, "invalid_transition", ex.getMessage());
        body.put("currentStatus", ex.current().name());
        body.put("allowed", ex.allowed());
        return ResponseEntity.status(HttpStatus.CONFLICT).body(body);
    }

    @ExceptionHandler(InvalidAssigneeException.class)
    public ResponseEntity<Map<String, Object>> onInvalidAssignee(InvalidAssigneeException ex) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ProblemResponse.of(HttpStatus.BAD_REQUEST, "invalid_assignee", ex.getMessage()));
    }

    @ExceptionHandler(CommentNotFoundException.class)
    public ResponseEntity<Map<String, Object>> onCommentNotFound(CommentNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ProblemResponse.of(HttpStatus.NOT_FOUND, "comment_not_found", ex.getMessage()));
    }

    @ExceptionHandler(LabelNotFoundException.class)
    public ResponseEntity<Map<String, Object>> onLabelNotFound(LabelNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ProblemResponse.of(HttpStatus.NOT_FOUND, "label_not_found", ex.getMessage()));
    }

    @ExceptionHandler(OptimisticLockingFailureException.class)
    public ResponseEntity<Map<String, Object>> onConcurrentUpdate(OptimisticLockingFailureException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ProblemResponse.of(HttpStatus.CONFLICT, "concurrent_update",
                        "The resource changed during this request. Reload it before retrying."));
    }

    @ExceptionHandler(LabelNameTakenException.class)
    public ResponseEntity<Map<String, Object>> onLabelNameTaken(LabelNameTakenException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ProblemResponse.of(HttpStatus.CONFLICT, "label_name_taken", ex.getMessage()));
    }

    @ExceptionHandler(CommentVersionConflictException.class)
    public ResponseEntity<Map<String, Object>> onCommentVersionConflict(CommentVersionConflictException ex) {
        Map<String, Object> body = ProblemResponse.of(HttpStatus.CONFLICT, "version_conflict", ex.getMessage());
        body.put("currentVersion", ex.currentVersion());
        return ResponseEntity.status(HttpStatus.CONFLICT).body(body);
    }
}
