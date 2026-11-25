package com.nexus.api.ai.application.service;

/** Every assistant slot of this instance is answering a question; try again shortly (503 {@code ai_busy}). */
public class AiBusyException extends RuntimeException {

    public AiBusyException() {
        super("The assistant is busy; try again shortly.");
    }
}
