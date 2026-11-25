package com.nexus.api.ai.application.service;

import java.util.Map;

/**
 * A tool the model asked to call. {@code arguments} come from the MODEL: untrusted
 * input, validated by the tool before anything runs (ADR-049) - exactly like a
 * request body.
 */
public record ToolCall(String name, Map<String, Object> arguments) {

    public ToolCall {
        arguments = arguments == null ? Map.of() : Map.copyOf(arguments);
    }
}
