package com.nexus.api.ai.application.service;

import java.util.Map;

/** A tool offered to the model: name, what it does, its JSON-Schema parameters. */
public record ToolDefinition(String name, String description, Map<String, Object> parameters) {
}
