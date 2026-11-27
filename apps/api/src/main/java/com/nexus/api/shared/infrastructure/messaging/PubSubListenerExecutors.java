package com.nexus.api.shared.infrastructure.messaging;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * The executor a Redis Pub/Sub listener container dispatches on (ROADMAP 13.2, ADR-064).
 *
 * <p>Without one, {@code RedisMessageListenerContainer} uses a {@code SimpleAsyncTaskExecutor}:
 * a NEW platform thread per message. The load test measured 87,675 threads in one run, with no
 * bound: a burst of writes was a burst of threads.
 *
 * <p>The executor here has ONE thread, so messages keep their publish order, and a bounded
 * queue. The listeners are cheap (a local map eviction, a hand-off to the in-memory STOMP
 * broker), so one thread keeps up. Both channels are best effort (ADR-032, ADR-033), so a full
 * queue DROPS the message. The drop is counted in
 * {@code nexus.pubsub.dropped{listener}} and logged at most once a minute. It never blocks
 * Redis' event loop.
 */
public final class PubSubListenerExecutors {

    private static final Logger log = LoggerFactory.getLogger(PubSubListenerExecutors.class);
    private static final long WARN_EVERY_MILLIS = 60_000;

    private PubSubListenerExecutors() {
    }

    public static ThreadPoolTaskExecutor bounded(String listener, int queueCapacity, MeterRegistry meters) {
        Counter dropped = meters.counter("nexus.pubsub.dropped", "listener", listener);
        AtomicLong lastWarn = new AtomicLong();
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setThreadNamePrefix(listener + "-");
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(1);
        executor.setQueueCapacity(queueCapacity);
        executor.setRejectedExecutionHandler((task, pool) -> {
            dropped.increment();
            long now = System.currentTimeMillis();
            long previous = lastWarn.get();
            if (now - previous >= WARN_EVERY_MILLIS && lastWarn.compareAndSet(previous, now)) {
                log.warn("pub/sub listener {}: queue full ({} messages), dropping messages", listener, queueCapacity);
            }
        });
        executor.setWaitForTasksToCompleteOnShutdown(false);
        return executor;
    }
}
