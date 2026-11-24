package com.nexus.api.shared.infrastructure.messaging;

/** Where the outbox relay sends events beyond this process (ADR-027). */
public interface EventBroker {

    /**
     * Returns only once the broker has CONFIRMED the message (publisher confirms).
     *
     * @throws BrokerUnavailableException if it could not be confirmed - transient by definition:
     *         the relay retries without ever declaring the event dead for it
     */
    void publish(OutboundEvent event);
}
