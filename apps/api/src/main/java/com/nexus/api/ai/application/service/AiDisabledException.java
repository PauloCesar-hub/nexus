package com.nexus.api.ai.application.service;

/** No provider configured ({@code nexus.ai.provider=none}, the default): the AI features are off. */
public class AiDisabledException extends RuntimeException {

    public AiDisabledException() {
        super("AI features are not enabled.");
    }
}
