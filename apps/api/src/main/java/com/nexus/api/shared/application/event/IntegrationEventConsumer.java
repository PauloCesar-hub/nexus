package com.nexus.api.shared.application.event;

import java.util.Set;
import java.util.UUID;

/**
 * Reacts to integration events delivered by the outbox relay (ADR-025).
 *
 * <p>Runs INSIDE the relay's transaction, together with marking the event
 * delivered: for effects in this database, a successful delivery happens once;
 * a failure rolls back both and the event is retried. Delivery is at least
 * once and unordered across events, so a consumer must be idempotent and must
 * decide from CURRENT state (or the event's own timestamp), never from "the
 * previous event I saw". Duplicates of the SAME event are filtered before
 * {@link #consume} by {@code ProcessedEvents} (ADR-028).
 */
public interface IntegrationEventConsumer {

    Set<Class<? extends IntegrationEvent>> consumes();

    /**
     * Stable name the deduplication record is kept under (ADR-028). Renaming it
     * makes in-flight duplicates look new: treat it like a table name.
     */
    default String consumerName() {
        return org.springframework.util.ClassUtils.getUserClass(getClass()).getSimpleName();
    }

    void consume(IntegrationEvent event, UUID eventId);
}
