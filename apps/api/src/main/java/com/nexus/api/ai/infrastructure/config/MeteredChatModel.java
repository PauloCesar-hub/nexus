package com.nexus.api.ai.infrastructure.config;

import com.nexus.api.ai.application.service.AiUnavailableException;
import com.nexus.api.ai.application.service.ChatModel;
import com.nexus.api.ai.application.service.ChatRequest;
import com.nexus.api.ai.application.service.ChatResult;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

/**
 * {@code nexus.ai.requests{provider, model, outcome}} (a timer) and
 * {@code nexus.ai.tokens{provider, model, kind=prompt|completion}} (ADR-049).
 * Contents are never measured or tagged - only counts and outcomes.
 */
final class MeteredChatModel implements ChatModel {

    private final ChatModel delegate;
    private final String model;
    private final MeterRegistry meters;

    MeteredChatModel(ChatModel delegate, String model, MeterRegistry meters) {
        this.delegate = delegate;
        this.model = model;
        this.meters = meters;
    }

    @Override
    public ChatResult chat(ChatRequest request) {
        Timer.Sample sample = Timer.start(meters);
        String outcome = "error";
        try {
            ChatResult result = delegate.chat(request);
            outcome = result.wantsTools() ? "tool_calls" : "text";
            meters.counter("nexus.ai.tokens", "provider", provider(), "model", model, "kind", "prompt")
                    .increment(result.usage().promptTokens());
            meters.counter("nexus.ai.tokens", "provider", provider(), "model", model, "kind", "completion")
                    .increment(result.usage().completionTokens());
            return result;
        } catch (AiUnavailableException unavailable) {
            outcome = unavailable.reason();
            throw unavailable;
        } finally {
            sample.stop(meters.timer("nexus.ai.requests", "provider", provider(), "model", model, "outcome", outcome));
        }
    }

    @Override
    public String provider() {
        return delegate.provider();
    }
}
