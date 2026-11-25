package com.nexus.api.ai.interfaces.rest;

import com.nexus.api.ai.application.service.AssistantService;
import com.nexus.api.shared.security.CurrentPrincipalHolder;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code POST /projects/{projectId}/assistant/questions} (ROADMAP 10.2, ADR-050). Not run
 * in the Idempotency-Key transaction: the model loop must not hold a connection.
 */
@RestController
public class AssistantController {

    public static final String PATH = "/projects/{projectId}/assistant/questions";

    private final AssistantService assistant;

    public AssistantController(AssistantService assistant) {
        this.assistant = assistant;
    }

    @PostMapping(PATH)
    public AssistantAnswerResponse ask(@PathVariable UUID projectId, @Valid @RequestBody AskRequest request) {
        UUID caller = CurrentPrincipalHolder.require().userId();
        return AssistantAnswerResponse.from(assistant.ask(projectId, caller, request.question()));
    }
}
