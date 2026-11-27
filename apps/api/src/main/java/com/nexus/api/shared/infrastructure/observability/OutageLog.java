package com.nexus.api.shared.infrastructure.observability;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;

/**
 * Logs a dependency outage ONCE: a WARN when it starts, an INFO with its length and the number of
 * operations it affected when it ends (ROADMAP 13.4, ADR-066).
 *
 * <p>Logging per failed operation turned a 60 s broker outage into 3,226 WARN lines (chaos finding
 * F6), and a database outage into an ERROR with a stack trace on every poll (F4). That noise comes
 * exactly when someone is reading the logs. Per-operation detail stays in the metrics
 * ({@code nexus.event.delivery}, {@code nexus.pubsub.dropped}).
 */
public final class OutageLog {

    private final Logger log;
    private final String dependency;
    private final Clock clock;
    private final AtomicReference<Instant> since = new AtomicReference<>();
    private final AtomicLong affected = new AtomicLong();

    public OutageLog(Logger log, String dependency, Clock clock) {
        this.log = log;
        this.dependency = dependency;
        this.clock = clock;
    }

    public OutageLog(Logger log, String dependency) {
        this(log, dependency, Clock.systemUTC());
    }

    /** One operation failed because the dependency is unavailable. Logs only the first of an outage. */
    public void failed(Throwable cause) {
        affected.incrementAndGet();
        if (since.compareAndSet(null, clock.instant())) {
            log.warn("{} unavailable ({}) - logged once; the end of the outage will be logged",
                    dependency, cause.getClass().getSimpleName());
        }
    }

    /** An operation succeeded. Ends the outage, if there was one. */
    public void succeeded() {
        Instant started = since.getAndSet(null);
        if (started != null) {
            log.info("{} available again after {} s ({} operations affected)", dependency,
                    Duration.between(started, clock.instant()).toSeconds(), affected.getAndSet(0));
        }
    }

    public boolean inOutage() {
        return since.get() != null;
    }
}
