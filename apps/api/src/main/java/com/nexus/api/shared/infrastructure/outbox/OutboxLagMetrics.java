package com.nexus.api.shared.infrastructure.outbox;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * {@code nexus.outbox.lag} (seconds): the age of the oldest event that is neither delivered nor
 * dead (ROADMAP 13.4, ADR-066).
 *
 * <p>Chaos finding F5: a dead worker was invisible. No alert fired, no log line appeared, and the
 * api stayed healthy, by design. The only symptom was users missing notifications. This gauge feeds
 * the {@code NexusOutboxLagging} alert. It covers a dead or stuck relay, a dead broker and slow
 * consumers alike.
 *
 * <p>It runs on EVERY instance, api role included, unlike the relay (ADR-030). An alert about a
 * dead worker cannot depend on the worker. The query reads the partial index
 * {@code idx_outbox_pending}: a handful of rows normally, a few thousand during an outage.
 * When the database cannot be read the value is NaN, which compares false in the alert. The
 * database outage has its own signals.
 */
@Component
public class OutboxLagMetrics {

    private final JdbcTemplate jdbc;
    private volatile double lagSeconds = Double.NaN;

    public OutboxLagMetrics(JdbcTemplate jdbc, MeterRegistry meters) {
        this.jdbc = jdbc;
        Gauge.builder("nexus.outbox.lag", this, OutboxLagMetrics::lagSeconds)
                .description("Age of the oldest undelivered outbox event (0 when none is pending)")
                .baseUnit("seconds")
                .register(meters);
    }

    @Scheduled(fixedDelayString = "${nexus.outbox.lag-interval:15s}", initialDelayString = "${nexus.outbox.lag-interval:15s}")
    public void refresh() {
        try {
            Double age = jdbc.queryForObject("SELECT COALESCE(EXTRACT(EPOCH FROM now() - min(created_at)), 0) "
                    + "FROM outbox_events WHERE published_at IS NULL AND dead_at IS NULL", Double.class);
            lagSeconds = age == null ? 0 : Math.max(0, age);
        } catch (DataAccessException unavailable) {
            lagSeconds = Double.NaN;
        }
    }

    double lagSeconds() {
        return lagSeconds;
    }
}
