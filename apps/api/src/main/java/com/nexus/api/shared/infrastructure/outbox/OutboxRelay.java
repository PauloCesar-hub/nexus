package com.nexus.api.shared.infrastructure.outbox;

import com.nexus.api.shared.application.event.IntegrationEvent;
import com.nexus.api.shared.application.event.IntegrationEventConsumer;
import com.nexus.api.shared.security.AuthenticatedPrincipal;
import com.nexus.api.shared.security.CurrentPrincipalHolder;
import com.nexus.api.shared.security.TenantContext;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Delivers outbox rows to {@link IntegrationEventConsumer}s (ROADMAP 5.1, ADR-025).
 *
 * <ul>
 *   <li><b>One transaction per event</b>: claim one due row with
 *       {@code FOR UPDATE SKIP LOCKED} (instances never block each other), run
 *       every consumer of its type inside that transaction, mark it published.
 *       A consumer failure rolls all of it back.</li>
 *   <li><b>Retry</b>: then, in a new transaction, {@code attempts + 1} and
 *       {@code available_at} pushed back exponentially (1 s ... 5 min). After
 *       {@code max-attempts} the row is <b>dead</b> - kept, logged at ERROR,
 *       never retried automatically. A payload that cannot be read is dead at
 *       once (poison message).</li>
 *   <li><b>Context replay</b>: the original request's tenant and caller are
 *       set while consumers run, so their own access checks and audit records
 *       (ADR-022/024) behave as in the request; cleared afterwards.</li>
 *   <li><b>No ordering guarantee</b> across events (several instances claim in
 *       parallel; retries reorder). Consumers decide from current state.</li>
 * </ul>
 */
@Component
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);
    private static final Duration MAX_BACKOFF = Duration.ofMinutes(5);

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final IntegrationEventTypes types;
    private final List<IntegrationEventConsumer> consumers;
    private final boolean enabled;
    private final int batchSize;
    private final int maxAttempts;
    private final Duration retention;

    public OutboxRelay(JdbcTemplate jdbc, TransactionTemplate transactions, IntegrationEventTypes types,
                       List<IntegrationEventConsumer> consumers,
                       @Value("${nexus.outbox.relay.enabled:true}") boolean enabled,
                       @Value("${nexus.outbox.relay.batch-size:100}") int batchSize,
                       @Value("${nexus.outbox.relay.max-attempts:10}") int maxAttempts,
                       @Value("${nexus.outbox.retention:7d}") Duration retention) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.types = types;
        this.consumers = List.copyOf(consumers);
        this.enabled = enabled;
        this.batchSize = batchSize;
        this.maxAttempts = maxAttempts;
        this.retention = retention;
    }

    @Scheduled(fixedDelayString = "${nexus.outbox.relay.poll-interval:500ms}")
    public void poll() {
        if (enabled) {
            drain();
        }
    }

    /** Delivers due events until none is left or a batch is done. Returns how many were handled. */
    public int drain() {
        int handled = 0;
        while (handled < batchSize && deliverOne()) {
            handled++;
        }
        return handled;
    }

    /** Everything due, however many batches it takes (tests; operators after an outage). */
    public int drainAll() {
        int total = 0;
        int handled;
        do {
            handled = drain();
            total += handled;
        } while (handled > 0);
        return total;
    }

    @Scheduled(fixedDelayString = "${nexus.outbox.cleanup-interval:1h}", initialDelayString = "1m")
    public void scheduledPurge() {
        if (enabled) {
            purgeDelivered();
        }
    }

    /** Deletes delivered rows older than the retention (dead rows are kept for a human). */
    public int purgeDelivered() {
        {
            int deleted = jdbc.update("DELETE FROM outbox_events WHERE id IN (SELECT id FROM outbox_events "
                    + "WHERE published_at < now() - make_interval(secs => ?) LIMIT 10000)", retention.toSeconds());
            if (deleted > 0) {
                log.info("outbox: purged {} delivered events older than {}", deleted, retention);
            }
            return deleted;
        }
    }

    private record Claimed(UUID id, String type, String payload, UUID tenantId, UUID actorId, int attempts) {
    }

    /** True if a row was claimed (delivered, scheduled for retry, or declared dead). */
    private boolean deliverOne() {
        Claimed[] failed = new Claimed[1];
        RuntimeException[] error = new RuntimeException[1];
        Boolean claimed;
        try {
            claimed = transactions.execute(status -> {
            List<Claimed> rows = jdbc.query("SELECT id, event_type, payload::text, tenant_id, actor_id, attempts "
                    + "FROM outbox_events WHERE published_at IS NULL AND dead_at IS NULL AND available_at <= now() "
                    + "ORDER BY available_at, created_at, id LIMIT 1 FOR UPDATE SKIP LOCKED",
                    (rs, i) -> new Claimed(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
                            rs.getObject(4, UUID.class), rs.getObject(5, UUID.class), rs.getInt(6)));
            if (rows.isEmpty()) {
                return false;
            }
            Claimed row = rows.get(0);
            IntegrationEvent event;
            try {
                event = read(row);
            } catch (RuntimeException poison) {
                jdbc.update("UPDATE outbox_events SET dead_at = now(), attempts = attempts + 1, last_error = ? "
                        + "WHERE id = ?", "poison: " + poison.getClass().getSimpleName(), row.id());
                log.error("outbox: event {} ({}) is unreadable - dead", row.id(), row.type());
                return true;
            }
            try {
                // Context stays set until AFTER commit: BEFORE_COMMIT writers (audit, outbox) of
                // events the consumers publish run AT commit and need the tenant (found by test).
                enterContext(row);
                dispatch(event, row.id());
                jdbc.update("UPDATE outbox_events SET published_at = now(), attempts = attempts + 1 WHERE id = ?",
                        row.id());
            } catch (RuntimeException consumerFailure) {
                failed[0] = row;
                error[0] = consumerFailure;
                status.setRollbackOnly();
            }
            return true;
            });
        } finally {
            clearContext();
        }
        if (failed[0] != null) {
            recordFailure(failed[0], error[0]);
        }
        return Boolean.TRUE.equals(claimed);
    }

    private IntegrationEvent read(Claimed row) {
        Class<? extends IntegrationEvent> type = types.typeOf(row.type())
                .orElseThrow(() -> new IllegalStateException("unknown event type " + row.type()));
        return OutboxWriter.JSON.readValue(row.payload(), type);
    }

    private void dispatch(IntegrationEvent event, UUID eventId) {
        for (IntegrationEventConsumer consumer : consumers) {
            if (consumer.consumes().contains(event.getClass())) {
                consumer.consume(event, eventId);
            }
        }
    }

    private void recordFailure(Claimed row, RuntimeException error) {
        int attempts = row.attempts() + 1;
        boolean dead = attempts >= maxAttempts;
        long backoffSeconds = Math.min(MAX_BACKOFF.toSeconds(), 1L << Math.min(attempts - 1, 20));
        transactions.executeWithoutResult(status -> jdbc.update("UPDATE outbox_events SET attempts = ?, last_error = ?, "
                        + "available_at = now() + make_interval(secs => ?), dead_at = CASE WHEN ? THEN now() END "
                        + "WHERE id = ? AND published_at IS NULL",
                attempts, error.getClass().getSimpleName(), backoffSeconds, dead, row.id()));
        if (dead) {
            log.error("outbox: event {} ({}) failed {} times - dead, needs attention", row.id(), row.type(), attempts,
                    error);
        } else {
            log.warn("outbox: event {} ({}) failed (attempt {}), retry in {} s: {}", row.id(), row.type(), attempts,
                    backoffSeconds, error.getClass().getSimpleName());
        }
    }

    private static void enterContext(Claimed row) {
        if (row.tenantId() != null) {
            TenantContext.enter(row.tenantId());
        }
        if (row.actorId() != null) {
            CurrentPrincipalHolder.set(new AuthenticatedPrincipal(row.actorId()));
            MDC.put("user_id", row.actorId().toString());
        }
        MDC.put("event_id", row.id().toString());
    }

    private static void clearContext() {
        TenantContext.clear();
        CurrentPrincipalHolder.clear();
        MDC.remove("user_id");
        MDC.remove("event_id");
    }

    /** For operators/tests: pending (not delivered, not dead) events. */
    public Map<String, Integer> backlog() {
        return Map.of(
                "pending", jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE published_at IS NULL "
                        + "AND dead_at IS NULL", Integer.class),
                "dead", jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE dead_at IS NOT NULL",
                        Integer.class));
    }
}
