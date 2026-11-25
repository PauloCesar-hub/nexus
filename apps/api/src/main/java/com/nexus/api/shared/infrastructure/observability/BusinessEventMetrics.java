package com.nexus.api.shared.infrastructure.observability;

import com.nexus.api.shared.application.event.IntegrationEvent;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Business metrics from the integration events every state change already
 * publishes (ROADMAP 9.5, ADR-048): {@code nexus.business.events{type}} -
 * issues created, deployments requested, incidents opened, logins, members
 * joining... one counter, no code in any context.
 *
 * <p>AFTER_COMMIT only: a rolled-back action is not a business fact. The tag is
 * the event's simple class name - a closed set (one per event class), never an
 * id or a tenant.
 */
@Component
public class BusinessEventMetrics {

    private final MeterRegistry meters;

    public BusinessEventMetrics(MeterRegistry meters) {
        this.meters = meters;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void on(IntegrationEvent event) {
        meters.counter("nexus.business.events", "type", event.getClass().getSimpleName()).increment();
    }
}
