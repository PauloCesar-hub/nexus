package com.nexus.api.shared.infrastructure.outbox;

import com.nexus.api.shared.application.event.IntegrationEvent;
import com.nexus.api.shared.application.event.IntegrationEventConsumer;
import com.nexus.api.shared.config.RuntimeRoles;
import com.nexus.api.shared.infrastructure.idempotency.ProcessedEvents;
import com.nexus.api.shared.infrastructure.messaging.BrokerUnavailableException;
import com.nexus.api.shared.infrastructure.messaging.EventBroker;
import com.nexus.api.shared.infrastructure.messaging.EventSubscription;
import com.nexus.api.shared.infrastructure.messaging.OutboundEvent;
import com.nexus.api.shared.infrastructure.observability.OutageLog;
import com.nexus.api.shared.infrastructure.persistence.DatabaseFailures;
import com.nexus.api.shared.security.AuthenticatedPrincipal;
import com.nexus.api.shared.security.CurrentPrincipalHolder;
import com.nexus.api.shared.security.TenantContext;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import com.nexus.api.shared.security.RequestContextTags;
import com.nexus.api.shared.infrastructure.observability.EventDeliveryObservation;
import com.nexus.api.shared.infrastructure.observability.TraceParents;
import io.opentelemetry.context.Scope;
import io.micrometer.observation.ObservationRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Delivers outbox rows to {@link IntegrationEventConsumer}s (ROADMAP 5.1, ADR-025).
 *
 * <ul>
 *   <li><b>Claim</b>: atomically reserve a due event and increment its attempt
 *       before calling consumers. The reservation expires if the process stops.</li>
 *   <li><b>Delivery</b>: lock the reserved attempt; consumer writes and
 *       publication commit together. On failure, record retry or dead state
 *       for that attempt. Other relays respect the reservation while rollback
 *       and retry bookkeeping take place.</li>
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
    private static final Duration CLAIM_LEASE = Duration.ofMinutes(1);
    private static final Duration BROKER_RETRY = Duration.ofSeconds(15);
    /** While the broker is down every row would fail: the poller waits this long between tries. */
    private static final Duration BROKER_PAUSE = Duration.ofSeconds(2);

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final IntegrationEventTypes types;
    private final List<IntegrationEventConsumer> consumers;
    private final ObjectProvider<EventBroker> broker;
    private final ProcessedEvents processedEvents;
    private final boolean enabled;
    private final int batchSize;
    private final int maxAttempts;
    private final Duration retention;
    private ObservationRegistry observations = ObservationRegistry.NOOP;
    // Outages are logged once each, not per event or per poll (chaos F4/F6, ADR-066).
    private final OutageLog brokerOutage = new OutageLog(log, "outbox: broker");
    private final OutageLog databaseOutage = new OutageLog(log, "outbox: database");
    private volatile Instant brokerPausedUntil = Instant.MIN;

    public OutboxRelay(JdbcTemplate jdbc, TransactionTemplate transactions, IntegrationEventTypes types,
                       List<IntegrationEventConsumer> consumers, ObjectProvider<EventBroker> broker,
                       ObjectProvider<EventSubscription> subscriptions,
                       ProcessedEvents processedEvents, RuntimeRoles roles,
                       @Value("${nexus.outbox.relay.enabled:true}") boolean enabled,
                       @Value("${nexus.outbox.relay.batch-size:100}") int batchSize,
                       @Value("${nexus.outbox.relay.max-attempts:10}") int maxAttempts,
                       @Value("${nexus.outbox.retention:7d}") Duration retention) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.types = types;
        // A consumer is LOCAL (fed by this relay) or REMOTE (fed by a broker subscription),
        // never both: otherwise it runs twice, and a remote consumer's failure would block
        // the outbox row - the event would never reach the broker (ADR-027, found by test).
        Set<IntegrationEventConsumer> remote = subscriptions.stream().map(EventSubscription::consumer)
                .collect(Collectors.toSet());
        this.consumers = consumers.stream().filter(c -> !remote.contains(c)).toList();
        this.broker = broker;
        this.processedEvents = processedEvents;
        this.enabled = enabled && roles.worker();   // only worker instances relay (ADR-030)
        this.batchSize = batchSize;
        this.maxAttempts = maxAttempts;
        this.retention = retention;
    }

    /** Optional: without a registry (unit tests), deliveries are not observed. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setObservations(ObservationRegistry observations) {
        this.observations = observations;
    }

    @Scheduled(fixedDelayString = "${nexus.outbox.relay.poll-interval:500ms}")
    public void poll() {
        if (!enabled || Instant.now().isBefore(brokerPausedUntil)) {
            return;
        }
        try {
            drain();
            databaseOutage.succeeded();
        } catch (RuntimeException failure) {
            if (!DatabaseFailures.isUnavailable(failure)) {
                throw failure;
            }
            // The scheduler would log an ERROR with a stack trace on every poll (chaos F4).
            databaseOutage.failed(failure);
        }
    }

    /**
     * Delivers due events until none is left or a batch is done. Returns how many were handled.
     * Stops at the first broker failure: while the broker is down, every other row would fail too.
     */
    public int drain() {
        int handled = 0;
        Outcome outcome;
        while (handled < batchSize && (outcome = deliverOne()) != Outcome.NONE) {
            handled++;
            if (outcome == Outcome.BROKER_DOWN) {
                break;
            }
        }
        return handled;
    }

    private enum Outcome { NONE, HANDLED, BROKER_DOWN }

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
            processedEvents.purgeOlderThanDays(30);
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

    private record Claimed(UUID id, String type, String payload, UUID tenantId, UUID actorId, int attempt,
                           boolean exhausted, Instant occurredAt, String traceParent) {
    }

    /** NONE if no row was due; otherwise a row was reserved, even when processing must be retried. */
    private Outcome deliverOne() {
        Claimed row = transactions.execute(status -> claim());
        if (row == null) {
            return Outcome.NONE;
        }
        if (row.exhausted()) {
            log.error("outbox: event {} ({}) exhausted its reservation attempts", row.id(), row.type());
            return Outcome.HANDLED;
        }

        try (Scope parent = TraceParents.resume(row.traceParent())) {
            // One span per event (9.1), a CHILD of the request that wrote it (9.2), tagged with its
            // tenant, actor and id.
            EventDeliveryObservation.of(observations, row.type(), "outbox", row.id())
                    .observe(() -> transactions.executeWithoutResult(status -> deliver(row)));
            brokerOutage.succeeded();
        } catch (RuntimeException consumerFailure) {
            recordFailure(row, consumerFailure);
            if (consumerFailure instanceof BrokerUnavailableException) {
                return Outcome.BROKER_DOWN;
            }
        } finally {
            clearContext();
        }
        return Outcome.HANDLED;
    }

    private Claimed claim() {
        return jdbc.query("""
                WITH claim AS (
                    SELECT id FROM outbox_events
                    WHERE published_at IS NULL AND dead_at IS NULL AND available_at <= now()
                    ORDER BY available_at, created_at, id LIMIT 1 FOR UPDATE SKIP LOCKED
                )
                UPDATE outbox_events e
                SET attempts = CASE WHEN e.attempts < ? THEN e.attempts + 1 ELSE e.attempts END,
                    available_at = now() + make_interval(secs => ?),
                    dead_at = CASE WHEN e.attempts >= ? THEN now() END
                FROM claim WHERE e.id = claim.id
                RETURNING e.id, e.event_type, e.payload::text, e.tenant_id, e.actor_id, e.attempts,
                          e.dead_at IS NOT NULL, e.occurred_at, e.trace_parent
                """,
                (rs, i) -> new Claimed(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
                        rs.getObject(4, UUID.class), rs.getObject(5, UUID.class), rs.getInt(6), rs.getBoolean(7),
                        rs.getTimestamp(8).toInstant(), rs.getString(9)),
                maxAttempts, CLAIM_LEASE.toSeconds(), maxAttempts).stream().findFirst().orElse(null);
    }

    private void deliver(Claimed row) {
        // Keep the row locked during consumer work. An expired reservation that
        // has already been claimed again cannot execute with its stale attempt.
        List<UUID> reserved = jdbc.queryForList("""
                SELECT id FROM outbox_events WHERE id = ? AND attempts = ?
                AND published_at IS NULL AND dead_at IS NULL FOR UPDATE
                """, UUID.class, row.id(), row.attempt());
        if (reserved.isEmpty()) {
            return;
        }
        IntegrationEvent event;
        try {
            event = read(row);
        } catch (RuntimeException poison) {
            jdbc.update("UPDATE outbox_events SET dead_at = now(), last_error = ? WHERE id = ?",
                    "poison: " + poison.getClass().getSimpleName(), row.id());
            log.error("outbox: event {} ({}) is unreadable - dead", row.id(), row.type());
            return;
        }
        enterContext(row);
        dispatch(event, row.id());
        // Broker last, still inside the transaction (ADR-027): if it does not CONFIRM, the
        // row stays unpublished and the local consumers' work rolls back with it - they are
        // idempotent and run again on the retry. Confirmed but commit lost = a duplicate on
        // the broker, never a loss; subscribers deduplicate on the message-id (5.3).
        EventBroker target = broker.getIfAvailable();
        if (target != null) {
            target.publish(new OutboundEvent(row.id(), row.type(), types.routingKeyOf(row.type()), row.payload(),
                    row.tenantId(), row.actorId(), row.occurredAt()));
        }
        jdbc.update("UPDATE outbox_events SET published_at = now() WHERE id = ?", row.id());
    }

    private IntegrationEvent read(Claimed row) {
        Class<? extends IntegrationEvent> type = types.typeOf(row.type())
                .orElseThrow(() -> new IllegalStateException("unknown event type " + row.type()));
        return OutboxWriter.JSON.readValue(row.payload(), type);
    }

    private void dispatch(IntegrationEvent event, UUID eventId) {
        for (IntegrationEventConsumer consumer : consumers) {
            if (consumer.consumes().contains(event.getClass())) {
                processedEvents.consumeOnce(consumer, event, eventId);   // a re-delivery is a no-op (ADR-028)
            }
        }
    }

    private void recordFailure(Claimed row, RuntimeException error) {
        if (error instanceof BrokerUnavailableException) {
            // Transient by definition: give the attempt back, wait, never declare dead for it.
            // A broker outage must delay events, not kill them after max-attempts (ADR-027).
            transactions.executeWithoutResult(status -> jdbc.update(
                    "UPDATE outbox_events SET attempts = attempts - 1, last_error = ?, "
                            + "available_at = now() + make_interval(secs => ?) "
                            + "WHERE id = ? AND attempts = ? AND published_at IS NULL AND dead_at IS NULL",
                    "BrokerUnavailableException", BROKER_RETRY.toSeconds(), row.id(), row.attempt()));
            brokerOutage.failed(error);
            brokerPausedUntil = Instant.now().plus(BROKER_PAUSE);
            return;
        }
        int attempts = row.attempt();
        boolean dead = attempts >= maxAttempts;
        long backoffSeconds = Math.min(MAX_BACKOFF.toSeconds(), 1L << Math.min(attempts - 1, 20));
        Integer updated = transactions.execute(status -> jdbc.update(
                "UPDATE outbox_events SET last_error = ?, available_at = now() + make_interval(secs => ?), "
                        + "dead_at = CASE WHEN ? THEN now() END "
                        + "WHERE id = ? AND attempts = ? AND published_at IS NULL AND dead_at IS NULL",
                error.getClass().getSimpleName(), backoffSeconds, dead, row.id(), attempts));
        if (updated == null || updated == 0) {
            return;
        }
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
            RequestContextTags.user(row.actorId());
        }
        RequestContextTags.event(row.id());
    }

    private static void clearContext() {
        TenantContext.clear();
        CurrentPrincipalHolder.clear();
        RequestContextTags.clearUserAndEvent();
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
