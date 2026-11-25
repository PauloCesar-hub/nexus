package com.nexus.api.ai.application.event;

import com.nexus.api.shared.application.event.IntegrationEvent;
import java.time.Instant;
import java.util.UUID;

/**
 * Someone asked the assistant about a project (ADR-050). The question and the answer are
 * NOT in the event - only how many tools ran and the closed outcome code.
 */
public record AssistantQuestionAnswered(UUID organizationId, UUID projectId, int toolCalls, String outcome,
                                        Instant occurredAt) implements IntegrationEvent {
}
