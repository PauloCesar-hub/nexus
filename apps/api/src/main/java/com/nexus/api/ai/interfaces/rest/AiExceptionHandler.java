package com.nexus.api.ai.interfaces.rest;

import com.nexus.api.ai.application.service.AiBusyException;
import com.nexus.api.ai.application.service.AiDisabledException;
import com.nexus.api.ai.application.service.AiUnavailableException;
import com.nexus.api.project.application.service.ProjectAccessDeniedException;
import com.nexus.api.shared.interfaces.rest.ProblemResponse;
import java.util.Map;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Domain exceptions of the ai context (layer 2). 429 is mapped globally. */
@RestControllerAdvice(assignableTypes = AssistantController.class)
@Order(Ordered.HIGHEST_PRECEDENCE + 10) // after FrameworkExceptionHandler, see its Javadoc
public class AiExceptionHandler {

    /** Same 404 whether the project doesn't exist or the caller can't see it (ADR-014). */
    @ExceptionHandler(ProjectAccessDeniedException.class)
    public ResponseEntity<Map<String, Object>> onProjectAccessDenied(ProjectAccessDeniedException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ProblemResponse.of(HttpStatus.NOT_FOUND, "project_not_found", "Project not found."));
    }

    @ExceptionHandler(AiDisabledException.class)
    public ResponseEntity<Map<String, Object>> onDisabled(AiDisabledException ex) {
        return unavailable("ai_disabled", ex.getMessage(), null);
    }

    /** The reason code stays in metrics; the client gets one fixed message (never provider text). */
    @ExceptionHandler(AiUnavailableException.class)
    public ResponseEntity<Map<String, Object>> onUnavailable(AiUnavailableException ex) {
        return unavailable("ai_unavailable", "The AI provider is unavailable. Try again later.", "30");
    }

    @ExceptionHandler(AiBusyException.class)
    public ResponseEntity<Map<String, Object>> onBusy(AiBusyException ex) {
        return unavailable("ai_busy", ex.getMessage(), "5");
    }

    private static ResponseEntity<Map<String, Object>> unavailable(String code, String message, String retryAfter) {
        ResponseEntity.BodyBuilder response = ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE);
        if (retryAfter != null) {
            response.header(HttpHeaders.RETRY_AFTER, retryAfter);
        }
        return response.body(ProblemResponse.of(HttpStatus.SERVICE_UNAVAILABLE, code, message));
    }
}
