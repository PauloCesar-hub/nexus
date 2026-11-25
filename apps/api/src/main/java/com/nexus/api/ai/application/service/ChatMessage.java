package com.nexus.api.ai.application.service;

import java.util.List;

/**
 * One message of a conversation. {@code toolCalls}: what an ASSISTANT asked to
 * call. {@code toolName}: which tool a TOOL message answers.
 */
public record ChatMessage(Role role, String content, List<ToolCall> toolCalls, String toolName) {

    public enum Role {
        SYSTEM,
        USER,
        ASSISTANT,
        TOOL
    }

    public ChatMessage {
        if (role == null) {
            throw new IllegalArgumentException("role is required");
        }
        content = content == null ? "" : content;
        toolCalls = toolCalls == null ? List.of() : List.copyOf(toolCalls);
    }

    public static ChatMessage system(String content) {
        return new ChatMessage(Role.SYSTEM, content, List.of(), null);
    }

    public static ChatMessage user(String content) {
        return new ChatMessage(Role.USER, content, List.of(), null);
    }

    public static ChatMessage tool(String toolName, String content) {
        return new ChatMessage(Role.TOOL, content, List.of(), toolName);
    }
}
