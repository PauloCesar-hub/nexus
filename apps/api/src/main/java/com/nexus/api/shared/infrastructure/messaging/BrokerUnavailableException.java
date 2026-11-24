package com.nexus.api.shared.infrastructure.messaging;

/**
 * The broker did not confirm a publish (down, unreachable, timeout, nack).
 * Transient: an outage must delay events, never kill them (ADR-027).
 */
public class BrokerUnavailableException extends RuntimeException {

    public BrokerUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
