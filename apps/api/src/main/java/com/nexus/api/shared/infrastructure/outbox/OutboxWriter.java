package com.nexus.api.shared.infrastructure.outbox;

import com.nexus.api.shared.infrastructure.observability.TraceParents;
import com.nexus.api.shared.application.event.IntegrationEvent;
import com.nexus.api.shared.security.AuthenticatedPrincipal;
import com.nexus.api.shared.security.CurrentPrincipalHolder;
import com.nexus.api.shared.security.TenantContext;
import java.sql.Timestamp;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import tools.jackson.databind.json.JsonMapper;

/**
 * Writes every published {@link IntegrationEvent} to {@code outbox_events} in
 * the publishing transaction (ROADMAP 5.1, ADR-025) - the second sanctioned
 * BEFORE_COMMIT listener after the audit trail ({@code EventListenerRules}).
 * The event exists if and only if the business change committed; a failed
 * insert fails the change. The request's tenant and caller are stored so the
 * relay can replay them for consumers.
 */
@Component
public class OutboxWriter {

    static final JsonMapper JSON = JsonMapper.builder().build();

    private final JdbcTemplate jdbc;
    private final IntegrationEventTypes types;

    public OutboxWriter(JdbcTemplate jdbc, IntegrationEventTypes types) {
        this.jdbc = jdbc;
        this.types = types;
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void on(IntegrationEvent event) {
        jdbc.update("INSERT INTO outbox_events (id, event_type, payload, tenant_id, actor_id, occurred_at, "
                        + "trace_parent) VALUES (?, ?, ?::jsonb, ?, ?, ?, ?)",
                UUID.randomUUID(), types.nameOf(event), JSON.writeValueAsString(event),
                TenantContext.current().orElse(null),
                CurrentPrincipalHolder.get().map(AuthenticatedPrincipal::userId).orElse(null),
                Timestamp.from(event.occurredAt()),
                TraceParents.current());   // the delivery continues this trace (9.2)
    }
}
