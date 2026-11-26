package com.nexus.api.ai.application.service;

/**
 * The model could not answer: down, timed out, too large, unreadable (ADR-049).
 * The message is a fixed description - never the provider's error text, which
 * may echo the prompt.
 */
public class AiUnavailableException extends RuntimeException {

    private final String reason;

    public AiUnavailableException(String reason, Throwable cause) {
        super("The AI provider is unavailable (" + reason + ").", cause);
        this.reason = reason;
    }

    /** A short code for metrics: timeout, http_status, too_large, unreadable, connection. */
    public String reason() {
        return reason;
    }
}
