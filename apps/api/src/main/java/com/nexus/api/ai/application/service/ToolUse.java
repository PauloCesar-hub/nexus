package com.nexus.api.ai.application.service;

/** One tool the model called while answering: a known wire name (or {@code unknown}) and its outcome code. */
public record ToolUse(String tool, String outcome) {
}
