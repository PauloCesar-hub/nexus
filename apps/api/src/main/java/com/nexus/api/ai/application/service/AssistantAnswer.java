package com.nexus.api.ai.application.service;

import java.util.List;

/** The assistant's answer (plain text, ADR-016), the model that wrote it, and the tools it used. */
public record AssistantAnswer(String answer, String model, List<ToolUse> toolCalls, String outcome) {
}
