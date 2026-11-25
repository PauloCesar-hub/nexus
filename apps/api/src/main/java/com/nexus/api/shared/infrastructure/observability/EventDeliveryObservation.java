package com.nexus.api.shared.infrastructure.observability;

import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import java.util.UUID;

/**
 * One observation per delivered integration event (ROADMAP 9.1, ADR-044), by
 * the outbox relay AND by broker listeners: a span of its own (so one event's
 * work is one trace entry, not mixed into a poll) and a timer
 * {@code nexus.event.delivery{event.type, transport, error}}. The event id is a
 * span attribute only (high cardinality: never a metric tag).
 */
public final class EventDeliveryObservation {

    public static final String NAME = "nexus.event.delivery";

    private EventDeliveryObservation() {
    }

    /** {@code transport}: {@code outbox} (relay, local consumers) or {@code broker} (RabbitMQ subscriber). */
    public static Observation of(ObservationRegistry registry, String eventType, String transport, UUID eventId) {
        return Observation.createNotStarted(NAME, registry)
                .lowCardinalityKeyValue("event.type", eventType == null ? "unknown" : eventType)
                .lowCardinalityKeyValue("transport", transport)
                .highCardinalityKeyValue("event.id", eventId.toString());
    }
}
