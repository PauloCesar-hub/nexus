package com.nexus.api.shared.infrastructure.outbox;

import static org.assertj.core.api.Assertions.assertThat;

import com.nexus.api.support.AbstractPostgresIntegrationTest;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/** Chaos F5 (ADR-066): a stalled outbox is visible as nexus.outbox.lag, whoever relays it. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class OutboxLagMetricsIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final double DAY = 86_400;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private OutboxLagMetrics lag;

    @Autowired
    private MeterRegistry meters;

    @Test
    void anUndeliveredEventAgesTheGaugeADeliveredOrDeadOneDoesNot() {
        // Days, not minutes: other tests leave pending rows (the relay is off in tests), up to the
        // suite's duration old. They must not decide either assertion.
        UUID stuck = insert("now() - interval '30 days'", null, null);
        UUID delivered = insert("now() - interval '90 days'", "now()", null);
        UUID dead = insert("now() - interval '60 days'", null, "now()");
        try {
            lag.refresh();
            double seconds = meters.get("nexus.outbox.lag").gauge().value();
            // Our 30-day-old event; never the delivered or dead ones (60-90 days).
            assertThat(seconds).isBetween(DAY * 30, DAY * 31);

            jdbc.update("UPDATE outbox_events SET published_at = now() WHERE id = ?", stuck);
            lag.refresh();
            assertThat(meters.get("nexus.outbox.lag").gauge().value()).isLessThan(DAY);
        } finally {
            jdbc.update("DELETE FROM outbox_events WHERE id IN (?, ?, ?)", stuck, delivered, dead);
        }
    }

    /** A dead event is invisible to the lag, so it needs its own gauge (ROADMAP 14.4). */
    @Test
    void onlyDeadEventsCountAsDeadUntilSomeoneHandlesThem() {
        lag.refresh();
        double before = meters.get("nexus.outbox.dead").gauge().value();   // other tests may leave dead rows
        UUID pending = insert("now()", null, null);
        UUID delivered = insert("now()", "now()", null);
        UUID dead = insert("now()", null, "now()");
        try {
            lag.refresh();
            assertThat(meters.get("nexus.outbox.dead").gauge().value()).isEqualTo(before + 1);

            jdbc.update("UPDATE outbox_events SET dead_at = NULL, attempts = 0, available_at = now() WHERE id = ?", dead);
            lag.refresh();
            assertThat(meters.get("nexus.outbox.dead").gauge().value()).as("replayed").isEqualTo(before);
        } finally {
            jdbc.update("DELETE FROM outbox_events WHERE id IN (?, ?, ?)", pending, delivered, dead);
        }
    }

    private UUID insert(String createdAt, String publishedAt, String deadAt) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO outbox_events (id, event_type, payload, occurred_at, created_at, published_at, dead_at) "
                + "VALUES (?, 'LoggedIn', '{}'::jsonb, now(), " + createdAt + ", " + publishedAt + ", " + deadAt + ")", id);
        return id;
    }
}
