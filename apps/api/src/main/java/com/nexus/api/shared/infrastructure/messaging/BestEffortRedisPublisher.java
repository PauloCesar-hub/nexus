package com.nexus.api.shared.infrastructure.messaging;

import com.nexus.api.shared.infrastructure.observability.OutageLog;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * A best-effort Redis PUBLISH that never makes its caller wait (ROADMAP 13.4, ADR-066).
 *
 * <p>Chaos finding F2: realtime pushes were published synchronously in {@code afterCommit}, on the
 * thread delivering the event, with the shared 2 s command timeout. A hung Redis then held every
 * delivery for 2 s, and the outbox backlog grew to about 2,000 events. {@code afterCommit} also
 * runs before the transaction's connection goes back to the pool. Realtime and cache invalidation
 * are best effort (ADR-031/032/033); they must never slow what is not.
 *
 * <ul>
 *   <li><b>Hand-off:</b> one thread, bounded queue ({@link PubSubListenerExecutors#bounded}), so
 *       publish order is kept and a full queue drops.</li>
 *   <li><b>Breaker:</b> after a failure, messages are dropped for {@code openFor} without asking
 *       Redis. Then one message probes it again.</li>
 *   <li><b>Visible:</b> every drop counts in {@code nexus.pubsub.dropped{listener}}, and the
 *       outage is logged once ({@link OutageLog}).</li>
 * </ul>
 */
public final class BestEffortRedisPublisher implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(BestEffortRedisPublisher.class);

    private final StringRedisTemplate redis;
    private final ThreadPoolTaskExecutor executor;
    private final Counter dropped;
    private final Duration openFor;
    private final Clock clock;
    private final OutageLog outage;
    private Instant openUntil = Instant.MIN;   // only the executor's single thread reads and writes it

    public BestEffortRedisPublisher(String name, StringRedisTemplate redis, MeterRegistry meters, Duration openFor,
                                    Clock clock) {
        this.redis = redis;
        this.openFor = openFor;
        this.clock = clock;
        this.dropped = meters.counter("nexus.pubsub.dropped", "listener", name);
        this.outage = new OutageLog(log, name + " (Redis publish)", clock);
        this.executor = PubSubListenerExecutors.bounded(name, 10_000, meters);
        this.executor.initialize();
    }

    public BestEffortRedisPublisher(String name, StringRedisTemplate redis, MeterRegistry meters) {
        this(name, redis, meters, Duration.ofSeconds(5), Clock.systemUTC());
    }

    /** Returns at once. The message is published later, or dropped and counted. */
    public void publish(String channel, String message) {
        executor.execute(() -> send(channel, message));
    }

    private void send(String channel, String message) {
        Instant now = clock.instant();
        if (now.isBefore(openUntil)) {
            dropped.increment();
            return;
        }
        try {
            redis.convertAndSend(channel, message);
            outage.succeeded();
        } catch (RuntimeException failure) {
            openUntil = now.plus(openFor);
            dropped.increment();
            outage.failed(failure);
        }
    }

    @Override
    public void destroy() {
        executor.shutdown();
    }
}
