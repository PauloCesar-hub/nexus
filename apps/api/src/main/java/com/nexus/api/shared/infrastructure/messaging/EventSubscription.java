package com.nexus.api.shared.infrastructure.messaging;

import com.nexus.api.shared.application.event.IntegrationEventConsumer;
import java.time.Duration;
import java.util.List;
import java.util.stream.IntStream;

/**
 * A consumer fed from the broker (ADR-027): a durable queue bound to
 * {@link EventTopology#EXCHANGE} with {@code bindingKeys}, its retry queue and
 * its dead-letter queue. Declare one as a bean; {@link MessagingConfig} builds
 * the topology and a manual-ack listener container for it.
 *
 * <p>Retries back off EXPONENTIALLY (ROADMAP 13.4, ADR-066): after failed attempt n the message
 * waits {@code retryDelay x 3^(n-1)}, capped at {@link #MAX_RETRY_DELAY}, minus up to 25 % jitter.
 * Chaos finding F4: 5 attempts 10 s apart, about 40 s, were outlasted by a 60 s database outage,
 * and events landed in the DLQ. With 8 attempts from 10 s the budget is about 37 minutes.
 *
 * @param maxAttempts deliveries before the message goes to the DLQ (1 = no retry)
 * @param retryDelay  the FIRST retry's delay; later ones grow 3x up to {@link #MAX_RETRY_DELAY}
 */
public record EventSubscription(String queue, List<String> bindingKeys, IntegrationEventConsumer consumer,
                                int maxAttempts, Duration retryDelay) {

    public EventSubscription {
        if (queue == null || queue.isBlank() || bindingKeys == null || bindingKeys.isEmpty() || consumer == null
                || maxAttempts < 1 || retryDelay == null || retryDelay.isNegative()) {
            throw new IllegalArgumentException("invalid subscription " + queue);
        }
        bindingKeys = List.copyOf(bindingKeys);
    }

    public static final Duration MAX_RETRY_DELAY = Duration.ofMinutes(10);
    static final int BACKOFF_FACTOR = 3;

    /** How long the message waits after its {@code failedAttempt}-th failed delivery (1-based). */
    public Duration retryDelay(int failedAttempt) {
        Duration delay = retryDelay;
        for (int n = 1; n < failedAttempt && delay.compareTo(MAX_RETRY_DELAY) < 0; n++) {
            delay = delay.multipliedBy(BACKOFF_FACTOR);
        }
        return delay.compareTo(MAX_RETRY_DELAY) > 0 ? MAX_RETRY_DELAY : delay;
    }

    /** The distinct delays, one retry queue each: a queue's TTL is fixed once it is declared. */
    public List<Duration> retryTiers() {
        return IntStream.range(1, maxAttempts).mapToObj(this::retryDelay).distinct().toList();
    }
}
