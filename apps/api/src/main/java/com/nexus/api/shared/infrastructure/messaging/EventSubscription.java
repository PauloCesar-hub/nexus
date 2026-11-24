package com.nexus.api.shared.infrastructure.messaging;

import com.nexus.api.shared.application.event.IntegrationEventConsumer;
import java.time.Duration;
import java.util.List;

/**
 * A consumer fed from the broker (ADR-027): a durable queue bound to
 * {@link EventTopology#EXCHANGE} with {@code bindingKeys}, its retry queue and
 * its dead-letter queue. Declare one as a bean; {@link MessagingConfig} builds
 * the topology and a manual-ack listener container for it.
 *
 * @param maxAttempts deliveries before the message goes to the DLQ (1 = no retry)
 * @param retryDelay  how long a failed message waits in the retry queue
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
}
