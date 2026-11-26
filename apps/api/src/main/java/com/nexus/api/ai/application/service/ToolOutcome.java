package com.nexus.api.ai.application.service;

/**
 * The result of one tool call: {@code outcome} is a closed code ({@code ok},
 * {@code not_found}, {@code forbidden}, {@code invalid_arguments}, {@code unknown_tool},
 * {@code result_too_large}, {@code budget_exhausted}); {@code content} is the JSON the model gets.
 */
public record ToolOutcome(String outcome, String content) {
}
