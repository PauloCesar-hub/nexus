package com.nexus.api.ai.interfaces.rest;

import com.nexus.api.ai.application.service.AssistantAnswer;
import java.util.List;

/**
 * The answer is PLAIN TEXT written by a model - clients escape it like any user text
 * (ADR-016). {@code toolCalls} says what was looked up, so the answer can be checked.
 */
public record AssistantAnswerResponse(String answer, String model, String outcome, List<ToolCallResponse> toolCalls) {

    public record ToolCallResponse(String tool, String outcome) {
    }

    static AssistantAnswerResponse from(AssistantAnswer a) {
        return new AssistantAnswerResponse(a.answer(), a.model(), a.outcome(),
                a.toolCalls().stream().map(u -> new ToolCallResponse(u.tool(), u.outcome())).toList());
    }
}
