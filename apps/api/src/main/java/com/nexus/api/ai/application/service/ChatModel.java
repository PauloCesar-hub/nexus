package com.nexus.api.ai.application.service;

/**
 * A chat-completion model behind a provider-neutral contract (ROADMAP 10.1,
 * ADR-049). One request, one complete reply (no streaming yet); the reply is
 * either text or tool calls for the caller to execute (10.2).
 *
 * <p>Implementations must: bound every call in time and size, never log message
 * contents (they are tenant data), and turn any provider failure into
 * {@link AiUnavailableException} - never a provider-specific exception.
 */
public interface ChatModel {

    ChatResult chat(ChatRequest request);

    /** For metrics and audit: e.g. {@code ollama}. Never part of a prompt. */
    String provider();
}
