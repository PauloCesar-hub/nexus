package com.nexus.api.incident.infrastructure.history;

import com.nexus.api.incident.domain.event.MetricSampleAccepted;
import com.nexus.api.incident.domain.repository.MetricHistory;
import java.util.concurrent.Executor;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Keeps an accepted sample's history AFTER COMMIT, on its own bounded executor (ADR-052):
 * ingestion never waits for the history store, and a full queue drops (counted) rather than
 * slowing the API. The rule evaluation already happened in the database - history is extra.
 */
@Component
class MetricHistoryWriter {

    private final MetricHistory history;
    private final Executor executor;

    MetricHistoryWriter(MetricHistory history, @Qualifier("metricHistoryExecutor") Executor executor) {
        this.history = history;
        this.executor = executor;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    void on(MetricSampleAccepted e) {
        executor.execute(() -> history.record(e.organizationId(), e.projectId(), e.environmentId(), e.metric(),
                e.value(), e.at()));
    }
}
