package com.nexus.api.shared.infrastructure.idempotency;

import com.nexus.api.shared.application.event.IntegrationEvent;
import com.nexus.api.shared.application.event.IntegrationEventConsumer;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Exactly-once EFFECTS on top of at-least-once delivery (ROADMAP 5.3, ADR-028).
 * The relay and the broker listeners call {@link #consumeOnce} instead of the
 * consumer directly: the (consumer, eventId) record is inserted in the SAME
 * transaction as the consumer's writes, so either both commit or neither - a
 * redelivered event finds the record and is skipped.
 */
@Component
public class ProcessedEvents {

    private static final Logger log = LoggerFactory.getLogger(ProcessedEvents.class);

    private final JdbcTemplate jdbc;

    public ProcessedEvents(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** @return true if the consumer ran, false if this event was already processed by it */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean consumeOnce(IntegrationEventConsumer consumer, IntegrationEvent event, UUID eventId) {
        int inserted = jdbc.update("INSERT INTO processed_events (consumer, event_id) VALUES (?, ?) "
                + "ON CONFLICT DO NOTHING", consumer.consumerName(), eventId);
        if (inserted == 0) {
            log.info("{}: duplicate of event {} skipped", consumer.consumerName(), eventId);
            return false;
        }
        consumer.consume(event, eventId);
        return true;
    }

    /** Retention: records older than {@code days} (default 30, well past any redelivery). */
    public int purgeOlderThanDays(int days) {
        return jdbc.update("DELETE FROM processed_events WHERE processed_at < now() - make_interval(days => ?)", days);
    }
}
