package com.nexus.api.ai.infrastructure.indexing;

import com.nexus.api.ai.application.service.EmbeddingModel;
import com.nexus.api.ai.application.service.IssueIndexer;
import com.nexus.api.shared.config.RuntimeRoles;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * Drives {@link IssueIndexer} (ADR-054) on ONE thread of its own - never Spring's shared
 * scheduler: a batch can wait on the model for minutes, and the outbox relay runs there.
 * Only on worker instances (ADR-030), only with retrieval enabled, and off in tests
 * ({@code nexus.ai.rag.indexer.enabled=false}; they call the indexer directly).
 */
@Component
public class IssueIndexScheduler implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(IssueIndexScheduler.class);
    static final int MAX_BATCHES_PER_RUN = 50;

    private final IssueIndexer indexer;
    private final boolean enabled;
    private final Duration pollInterval;
    private final Duration sweepInterval;
    private ScheduledExecutorService executor;

    public IssueIndexScheduler(IssueIndexer indexer, EmbeddingModel embeddings, RuntimeRoles roles,
                               @Value("${nexus.ai.rag.indexer.enabled:true}") boolean enabled,
                               @Value("${nexus.ai.rag.indexer.poll-interval:5s}") Duration pollInterval,
                               @Value("${nexus.ai.rag.indexer.sweep-interval:1m}") Duration sweepInterval) {
        this.indexer = indexer;
        this.enabled = enabled && roles.worker() && embeddings.enabled();
        this.pollInterval = pollInterval;
        this.sweepInterval = sweepInterval;
    }

    @Override
    public synchronized void start() {
        if (!enabled || executor != null) {
            return;
        }
        executor = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().name("ai-indexer").daemon()
                .factory());
        // One thread: the sweep and the batches never run at the same time.
        executor.scheduleWithFixedDelay(this::sweep, sweepInterval.toMillis(), sweepInterval.toMillis(),
                TimeUnit.MILLISECONDS);
        executor.scheduleWithFixedDelay(this::index, pollInterval.toMillis(), pollInterval.toMillis(),
                TimeUnit.MILLISECONDS);
    }

    private void index() {
        try {
            // Keep going while there is work, but give the sweep its turn on this thread.
            indexer.indexAvailable(MAX_BATCHES_PER_RUN);
        } catch (RuntimeException failure) {
            // A database hiccup must not cancel the schedule (an exception would end it for good).
            log.warn("ai index: batch failed ({})", failure.getClass().getSimpleName());
        }
    }

    private void sweep() {
        try {
            indexer.sweep();
        } catch (RuntimeException failure) {
            log.warn("ai index: sweep failed ({})", failure.getClass().getSimpleName());
        }
    }

    @Override
    public synchronized void stop() {
        if (executor != null) {
            executor.shutdownNow();
            executor = null;
        }
    }

    @Override
    public synchronized boolean isRunning() {
        return executor != null;
    }
}
