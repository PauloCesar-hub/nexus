package com.nexus.api.identity.infrastructure.persistence;

import com.nexus.api.shared.config.RuntimeRoles;
import com.nexus.api.shared.infrastructure.observability.OutageLog;
import com.nexus.api.shared.infrastructure.persistence.DatabaseFailures;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Deletes refresh tokens and login throttle rows that can no longer change any answer (ADR-071).
 *
 * <ul>
 *   <li><b>Refresh tokens: by the FAMILY's end, never the token's.</b> Until its family ends, an
 *       expired, rotated token is still evidence of reuse (ADR-020): without its row, a thief's
 *       copy would look like any unknown token and the stolen session would live on. After the
 *       family ends, presenting one gets the same 401 with or without the row.</li>
 *   <li><b>Login throttles: after the window.</b> The next attempt starts a new window anyway.
 *       Deleting a row earlier would hand out new password guesses (ADR-023).</li>
 *   <li><b>{@link #MARGIN} on top of both,</b> because the API's clock and the database's can
 *       differ. It is a constant on purpose: no setting can make the rules weaker.</li>
 *   <li><b>Bounded</b> (the scheduler also runs the outbox relay), one short transaction per
 *       batch. A row that someone is using is skipped, never waited for, and several workers can
 *       run this at once. A row changed in the meantime is checked again before it is deleted.</li>
 * </ul>
 * Only worker instances run it (ADR-030). Only counts are logged: never an e-mail, a hash or an id.
 */
@Component
public class ExpiredCredentialCleanup {

    static final Duration MARGIN = Duration.ofDays(1);
    static final int BATCH_SIZE = 1_000;
    static final int MAX_BATCHES = 10;

    /**
     * ARRAY(...) runs exactly once, so the LIMIT holds whatever plan is chosen, and the rows are then
     * deleted by primary key. A join read the whole table for every batch instead (found by the plan
     * test). Finding them uses idx_refresh_tokens_family_expiry (V35).
     */
    static final String DELETE_TOKENS = """
            DELETE FROM refresh_tokens WHERE id = ANY (ARRAY(
                SELECT id FROM refresh_tokens
                WHERE family_expires_at < now() - make_interval(secs => ?)
                ORDER BY family_expires_at LIMIT ? FOR UPDATE SKIP LOCKED))""";

    /** The same, using idx_login_throttles_window (V15). */
    static final String DELETE_THROTTLES = """
            DELETE FROM login_throttles WHERE email_key = ANY (ARRAY(
                SELECT email_key FROM login_throttles
                WHERE window_started_at < now() - make_interval(secs => ?)
                ORDER BY window_started_at LIMIT ? FOR UPDATE SKIP LOCKED))""";

    private static final Logger log = LoggerFactory.getLogger(ExpiredCredentialCleanup.class);

    private final JdbcTemplate jdbc;
    private final boolean enabled;
    private final Duration throttleAge;
    private final Counter tokens;
    private final Counter throttles;
    private final OutageLog databaseOutage = new OutageLog(log, "credential cleanup: database");

    public ExpiredCredentialCleanup(JdbcTemplate jdbc, RuntimeRoles roles, MeterRegistry meters,
                                    @Value("${nexus.security.credential-cleanup.enabled:true}") boolean enabled,
                                    // The SAME property as LoginThrottle: a longer window keeps its rows longer.
                                    @Value("${nexus.security.login-throttle.window:15m}") Duration throttleWindow) {
        this.jdbc = jdbc;
        this.enabled = enabled && roles.worker();
        this.throttleAge = throttleWindow.plus(MARGIN);
        this.tokens = counter(meters, "refresh_token");
        this.throttles = counter(meters, "login_throttle");
    }

    private static Counter counter(MeterRegistry meters, String kind) {
        return Counter.builder("nexus.security.credentials.purged").tag("kind", kind)
                .description("Expired refresh tokens and login throttle rows deleted").register(meters);
    }

    @Scheduled(fixedDelayString = "${nexus.security.credential-cleanup.interval:1h}", initialDelayString = "5m")
    public void scheduled() {
        if (!enabled) {
            return;
        }
        try {
            run(BATCH_SIZE, MAX_BATCHES);
            databaseOutage.succeeded();
        } catch (RuntimeException failure) {
            if (!DatabaseFailures.isUnavailable(failure)) {
                throw failure;
            }
            databaseOutage.failed(failure);   // the next run continues where this one stopped
        }
    }

    record Purged(int tokens, int throttles) {
    }

    Purged run(int batchSize, int maxBatches) {
        Purged purged = new Purged(purge(DELETE_TOKENS, MARGIN, batchSize, maxBatches, tokens),
                purge(DELETE_THROTTLES, throttleAge, batchSize, maxBatches, throttles));
        if (purged.tokens() > 0 || purged.throttles() > 0) {
            log.info("credential cleanup: deleted {} refresh tokens of ended sessions and {} ended login throttles",
                    purged.tokens(), purged.throttles());
        }
        return purged;
    }

    /** Each batch is its own transaction (auto-commit): nothing stays locked between batches. */
    private int purge(String sql, Duration age, int batchSize, int maxBatches, Counter counter) {
        int total = 0;
        for (int batch = 0; batch < maxBatches; batch++) {
            int deleted = jdbc.update(sql, age.toSeconds(), batchSize);
            counter.increment(deleted);
            total += deleted;
            if (deleted < batchSize) {
                break;
            }
        }
        return total;
    }
}
