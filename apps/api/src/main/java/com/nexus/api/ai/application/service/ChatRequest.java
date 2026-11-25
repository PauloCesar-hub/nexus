package com.nexus.api.ai.application.service;

import java.util.List;

/** Messages (oldest first), the tools offered, and an upper bound on the reply length. */
public record ChatRequest(List<ChatMessage> messages, List<ToolDefinition> tools, int maxTokens) {

    public ChatRequest {
        if (messages == null || messages.isEmpty()) {
            throw new IllegalArgumentException("at least one message");
        }
        if (maxTokens < 1) {
            throw new IllegalArgumentException("maxTokens must be positive");
        }
        messages = List.copyOf(messages);
        tools = tools == null ? List.of() : List.copyOf(tools);
    }
}
