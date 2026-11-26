package com.nexus.api.ai.application.service;

import com.nexus.api.ai.domain.model.IndexTarget;
import com.nexus.api.ai.domain.model.IndexClaim;
import com.nexus.api.ai.domain.repository.IssueEmbeddingIndex;
import com.nexus.api.issue.application.query.IssueDirectory;
import com.nexus.api.issue.application.query.IssueLocation;
import com.nexus.api.issue.application.query.IssueText;
import com.nexus.api.project.application.query.ProjectDirectory;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Makes the vectors (ROADMAP 10.3, ADR-054). Called by the scheduler on worker instances, and
 * by tests directly. Deliberately NOT transactional: every database step is its own short
 * statement, and the model call - seconds - happens with no transaction and no connection held.
 *
 * <ol>
 *   <li>claim pending rows for a lease (several indexers never take the same row);</li>
 *   <li>read the CURRENT text through the issue context (trashed or gone = drop the row);</li>
 *   <li>embed it, then store the vector only if the row's revision is unchanged - an edit
 *       during the model call leaves the row pending, and the next batch embeds the new text.</li>
 * </ol>
 * A failed model call is retried with exponential backoff; it never blocks the other rows.
 */
@Service
public class IssueIndexer {

    private static final Logger log = LoggerFactory.getLogger(IssueIndexer.class);
    static final Duration FIRST_BACKOFF = Duration.ofSeconds(30);
    static final Duration MAX_BACKOFF = Duration.ofHours(1);

    private final IssueEmbeddingIndex index;
    private final IssueDirectory issues;
    private final ProjectDirectory projects;
    private final EmbeddingModel embeddings;
    private final MeterRegistry meters;
    private final int batchSize;
    private final Duration lease;

    // Backfill progress of THIS instance: a restart starts a new pass (idempotent, ON CONFLICT DO NOTHING).
    private volatile UUID backfillCursor;
    private volatile boolean backfillDone;
    private volatile boolean otherModelsDone;

    public IssueIndexer(IssueEmbeddingIndex index, IssueDirectory issues, ProjectDirectory projects,
                        EmbeddingModel embeddings, MeterRegistry meters,
                        @Value("${nexus.ai.rag.indexer.batch-size:10}") int batchSize,
                        @Value("${nexus.ai.rag.indexer.lease:10m}") Duration lease) {
        this.index = index;
        this.issues = issues;
        this.projects = projects;
        this.embeddings = embeddings;
        this.meters = meters;
        this.batchSize = batchSize;
        this.lease = lease;
    }

    /** One batch of pending rows. Returns how many rows were claimed (0 = nothing to do). */
    public int indexBatch() {
        if (!embeddings.enabled()) {
            return 0;
        }
        List<IndexClaim> claimed = index.claim(batchSize, lease);
        for (IndexClaim claim : claimed) {
            count(indexOne(claim));
        }
        return claimed.size();
    }

    /**
     * Batches until nothing is claimable, at most {@code maxBatches} of them. The bound matters:
     * a failed row is only kept out of the next claim by its lease, so a bug there would loop
     * forever - and on the scheduler's single thread, a long queue must still let the sweep run.
     * Returns how many rows were claimed.
     */
    public int indexAvailable(int maxBatches) {
        int total = 0;
        for (int batch = 0; batch < maxBatches; batch++) {
            int claimed = indexBatch();
            if (claimed == 0) {
                break;
            }
            total += claimed;
        }
        return total;
    }

    /** Everything pending now (tests; operators after an outage), bounded like {@link #indexAvailable}. */
    public int indexAll() {
        return indexAvailable(1_000);
    }

    private String indexOne(IndexClaim claim) {
        Optional<IssueText> text = issues.textOf(claim.issueId());
        if (text.isEmpty()) {
            index.forget(claim.issueId(), claim.revision());
            return "gone";
        }
        float[] vector;
        try {
            vector = embeddings.embed(document(text.get()), EmbeddingModel.Purpose.DOCUMENT);
        } catch (AiUnavailableException unavailable) {
            index.retryLater(claim.issueId(), claim.revision(), backoff(claim.attempts()));
            log.warn("ai index: issue {} not embedded ({}), attempt {}", claim.issueId(), unavailable.reason(),
                    claim.attempts() + 1);
            return "failed";
        }
        return index.store(claim.issueId(), claim.revision(), embeddings.model(), vector) ? "indexed" : "changed";
    }

    /**
     * One step of the catch-up work, bounded: queue issues that have no row yet (issues created
     * before retrieval was turned on, or while it was off), then re-queue vectors of a previous
     * model. Each finishes once per process start. Returns how many rows it queued.
     */
    public int sweep() {
        if (!embeddings.enabled()) {
            return 0;
        }
        int queued = 0;
        if (!backfillDone) {
            List<IssueLocation> page = issues.activeAfter(backfillCursor, batchSize * 10);
            Map<UUID, Optional<UUID>> organizations = new HashMap<>();
            List<IndexTarget> targets = new ArrayList<>();
            for (IssueLocation issue : page) {
                organizations.computeIfAbsent(issue.projectId(), projects::organizationIdOf)
                        .ifPresent(org -> targets.add(new IndexTarget(issue.issueId(), org,
                                issue.projectId())));
            }
            queued += index.addMissing(targets);
            if (!page.isEmpty()) {
                backfillCursor = page.getLast().issueId();
            }
            backfillDone = page.size() < batchSize * 10;
        }
        if (!otherModelsDone) {
            int requeued = index.markOtherModelsPending(embeddings.model(), batchSize * 10);
            otherModelsDone = requeued == 0;
            queued += requeued;
        }
        return queued;
    }

    /** Runs {@link #sweep()} until there is nothing left to catch up (tests). */
    public void sweepAll() {
        while (embeddings.enabled() && (!backfillDone || !otherModelsDone)) {
            sweep();
        }
    }

    /** Forgets this process's catch-up progress, as a restart would (tests). */
    public void restartCatchUp() {
        backfillCursor = null;
        backfillDone = false;
        otherModelsDone = false;
    }

    static Duration backoff(int attempts) {
        Duration wait = FIRST_BACKOFF.multipliedBy(1L << Math.min(attempts, 10));
        return wait.compareTo(MAX_BACKOFF) > 0 ? MAX_BACKOFF : wait;
    }

    static String document(IssueText text) {
        return text.description() == null || text.description().isBlank()
                ? text.title()
                : text.title() + "\n\n" + text.description();
    }

    private void count(String outcome) {
        meters.counter("nexus.ai.index.updates", "outcome", outcome).increment();
    }
}
