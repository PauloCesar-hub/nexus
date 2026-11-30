package com.nexus.api.shared.infrastructure.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nexus.api.support.AbstractPostgresIntegrationTest;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/** A dead event that must not be replayed can be dismissed (ADR-066): kept, with a reason, and no longer alerting. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class OutboxDismissalIntegrationTest extends AbstractPostgresIntegrationTest {

    /** The runbook's statement (docs/operations/runbooks.md, NexusOutboxDeadEvents). */
    private static final String DISMISS = "UPDATE outbox_events SET dismissed_at = now(), dismissal_reason = ? "
            + "WHERE id = ? AND dead_at IS NOT NULL AND dismissed_at IS NULL";
    /** The runbook's replay statement. */
    private static final String REPLAY = "UPDATE outbox_events SET dead_at = NULL, attempts = 0, available_at = now() "
            + "WHERE id = ? AND dead_at IS NOT NULL AND dismissed_at IS NULL AND published_at IS NULL";

    private final UUID id = UUID.randomUUID();

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private OutboxLagMetrics metrics;
    @Autowired
    private OutboxRelay relay;
    @Autowired
    private MeterRegistry meters;

    @AfterEach
    void remove() {
        jdbc.update("DELETE FROM outbox_events WHERE id = ?", id);
    }

    @ParameterizedTest
    @ValueSource(strings = {"HANDLED_MANUALLY", "NO_LONGER_RELEVANT", "UNSAFE_TO_REPLAY"})
    void aDismissedEventStopsAlertingAndStaysInTheTable(String reason) {
        double before = deadGauge();
        insert("now()");
        assertThat(deadGauge()).isEqualTo(before + 1);

        assertThat(jdbc.update(DISMISS, reason, id)).isEqualTo(1);

        assertThat(deadGauge()).as("no longer alerts").isEqualTo(before);
        assertThat(jdbc.queryForMap("SELECT dead_at IS NOT NULL AND dismissed_at IS NOT NULL AS kept, dismissal_reason, "
                + "payload::text AS payload FROM outbox_events WHERE id = ?", id))
                .containsEntry("kept", true).containsEntry("dismissal_reason", reason).containsEntry("payload", "{}");
        assertThat(jdbc.update(DISMISS, reason, id)).as("a second dismissal changes nothing").isZero();
    }

    @Test
    void theRelayAndThePurgeLeaveADismissedEventAlone() {
        insert("now() - interval '60 days'");
        jdbc.update(DISMISS, "NO_LONGER_RELEVANT", id);

        relay.drainAll();
        relay.purgeDelivered();

        assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE id = ? AND published_at IS NULL "
                + "AND dead_at IS NOT NULL AND dismissed_at IS NOT NULL AND attempts = 0", Integer.class, id)).isEqualTo(1);
    }

    @Test
    void aDismissedEventCannotBeReplayedByMistake() {
        insert("now()");
        jdbc.update(DISMISS, "UNSAFE_TO_REPLAY", id);

        assertThat(jdbc.update(REPLAY, id)).as("the runbook's replay skips it").isZero();
        // An older replay command, or one typed from memory, has no dismissed_at condition.
        assertRefused(() -> jdbc.update("UPDATE outbox_events SET dead_at = NULL, attempts = 0, available_at = now() "
                + "WHERE id = ? AND dead_at IS NOT NULL AND published_at IS NULL", id));
    }

    @Test
    void onlyADeadEventCanBeDismissed() {
        insert("NULL");
        assertThat(jdbc.update(DISMISS, "NO_LONGER_RELEVANT", id)).as("the runbook's statement skips it").isZero();
        assertRefused(() -> jdbc.update("UPDATE outbox_events SET dismissed_at = now(), "
                + "dismissal_reason = 'NO_LONGER_RELEVANT' WHERE id = ?", id));
    }

    @Test
    void theReasonIsRequiredAndComesFromAClosedList() {
        insert("now()");
        assertRefused(() -> jdbc.update(DISMISS, null, id));
        assertRefused(() -> jdbc.update(DISMISS, "customer asked", id));
        assertRefused(() -> jdbc.update("UPDATE outbox_events SET dismissal_reason = 'UNSAFE_TO_REPLAY' WHERE id = ?", id));
    }

    @Test
    void theConstraintIsValidated() {
        assertThat(jdbc.queryForObject("SELECT convalidated FROM pg_constraint WHERE conname = 'chk_outbox_dismissal' "
                + "AND conrelid = 'outbox_events'::regclass", Boolean.class)).isTrue();
    }

    private static void assertRefused(org.assertj.core.api.ThrowableAssert.ThrowingCallable sql) {
        assertThatThrownBy(sql).isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("chk_outbox_dismissal");
    }

    private double deadGauge() {
        metrics.refresh();
        return meters.get("nexus.outbox.dead").gauge().value();
    }

    private void insert(String deadAt) {
        jdbc.update("INSERT INTO outbox_events (id, event_type, payload, occurred_at, created_at, available_at, dead_at) "
                + "VALUES (?, 'LoggedIn', '{}'::jsonb, now(), now(), now() - interval '1 hour', " + deadAt + ")", id);
    }
}
