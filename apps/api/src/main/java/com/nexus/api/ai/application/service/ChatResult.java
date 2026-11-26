package com.nexus.api.ai.application.service;

import java.time.Duration;

/** The reply, the model that produced it, token usage (when the provider reports it) and latency. */
public record ChatResult(ChatMessage message, String model, Usage usage, Duration latency) {

    public record Usage(long promptTokens, long completionTokens) {
    }

    public boolean wantsTools() {
        return !message.toolCalls().isEmpty();
    }
}
