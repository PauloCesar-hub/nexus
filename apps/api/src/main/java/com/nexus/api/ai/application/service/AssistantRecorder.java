package com.nexus.api.ai.application.service;

import com.nexus.api.ai.application.event.AssistantQuestionAnswered;
import java.time.Instant;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Publishes {@link AssistantQuestionAnswered} in its OWN short transaction, after the
 * model loop - which runs without one (ADR-050), so this is not a nested REQUIRES_NEW.
 */
@Service
public class AssistantRecorder {

    private final ApplicationEventPublisher events;

    public AssistantRecorder(ApplicationEventPublisher events) {
        this.events = events;
    }

    @Transactional
    public void answered(AssistantScope scope, int toolCalls, String outcome) {
        events.publishEvent(new AssistantQuestionAnswered(scope.organizationId(), scope.projectId(), toolCalls,
                outcome, Instant.now()));
    }
}
