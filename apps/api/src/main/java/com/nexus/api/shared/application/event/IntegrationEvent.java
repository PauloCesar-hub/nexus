package com.nexus.api.shared.application.event;

import java.time.Instant;

/**
 * Marks a fact one bounded context announces to the others (ADR-025). Every
 * implementation is written to the outbox in the publishing transaction and
 * delivered at least once by the relay - consumers must be idempotent and must
 * not rely on ordering between events.
 *
 * <p>The outbox stores the type by {@link Class#getSimpleName()}: simple names
 * must stay unique across contexts, and renaming an event is a breaking change
 * for rows still in flight.
 */
public interface IntegrationEvent {

    Instant occurredAt();
}
