package com.nexus.api.ai.domain.model;

/**
 * The model asked for a tool with arguments that do not fit its schema. Answered TO THE
 * MODEL as a tool error - never an HTTP status (it is not the user's input).
 */
public class InvalidToolArgumentsException extends RuntimeException {

    public InvalidToolArgumentsException(String message) {
        super(message);
    }
}
