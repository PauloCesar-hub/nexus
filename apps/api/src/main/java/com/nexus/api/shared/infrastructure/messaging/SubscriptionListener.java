package com.nexus.api.shared.infrastructure.messaging;

import com.nexus.api.shared.application.event.IntegrationEvent;
import com.nexus.api.shared.infrastructure.idempotency.ProcessedEvents;
import com.nexus.api.shared.infrastructure.outbox.IntegrationEventTypes;
import com.nexus.api.shared.security.AuthenticatedPrincipal;
import com.nexus.api.shared.security.CurrentPrincipalHolder;
import com.nexus.api.shared.security.TenantContext;
import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.Channel;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.listener.api.ChannelAwareMessageListener;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Manual-ack listener for one {@link EventSubscription} (ADR-027).
 *
 * <ul>
 *   <li>Success: the consumer runs in a database transaction with the
 *       publisher's tenant and caller replayed; ack after commit.</li>
 *   <li>Failure: re-published to {@code <queue>.retry} (its TTL dead-letters
 *       it back to the queue) with the attempt counter + 1, then ack; after
 *       {@code maxAttempts} it goes to {@code <queue>.dlq} instead.</li>
 *   <li>Poison (unknown type, unreadable body): straight to the DLQ - retrying
 *       cannot help.</li>
 * </ul>
 * A crash between re-publish and ack redelivers the original: delivery stays
 * at least once; consumers deduplicate on the message-id (5.3).
 */
final class SubscriptionListener implements ChannelAwareMessageListener {

    private static final Logger log = LoggerFactory.getLogger(SubscriptionListener.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final EventSubscription subscription;
    private final IntegrationEventTypes types;
    private final TransactionTemplate transactions;
    private final ProcessedEvents processedEvents;

    SubscriptionListener(EventSubscription subscription, IntegrationEventTypes types, TransactionTemplate transactions,
                         ProcessedEvents processedEvents) {
        this.subscription = subscription;
        this.types = types;
        this.transactions = transactions;
        this.processedEvents = processedEvents;
    }

    @Override
    public void onMessage(Message message, Channel channel) throws Exception {
        long tag = message.getMessageProperties().getDeliveryTag();
        Object rawAttempt = message.getMessageProperties().getHeaders().get(EventTopology.HEADER_ATTEMPT);
        int attempt = rawAttempt instanceof Number n ? n.intValue() : 1;
        IntegrationEvent event;
        UUID eventId;
        try {
            eventId = UUID.fromString(message.getMessageProperties().getMessageId());
            Class<? extends IntegrationEvent> type = types.typeOf(message.getMessageProperties().getType())
                    .orElseThrow(() -> new IllegalStateException("unknown type"));
            event = JSON.readValue(new String(message.getBody(), StandardCharsets.UTF_8), type);
        } catch (RuntimeException poison) {
            forward(channel, message, EventTopology.deadLetterQueue(subscription.queue()), attempt,
                    "poison: " + poison.getClass().getSimpleName());
            channel.basicAck(tag, false);
            log.error("{}: unreadable message {} sent to the DLQ", subscription.queue(),
                    message.getMessageProperties().getMessageId());
            return;
        }
        try {
            enterContext(message, eventId);
            // Duplicate deliveries (crash before ack, outbox re-publish) are skipped here (ADR-028).
            transactions.executeWithoutResult(status ->
                    processedEvents.consumeOnce(subscription.consumer(), event, eventId));
            channel.basicAck(tag, false);
        } catch (RuntimeException failure) {
            boolean exhausted = attempt >= subscription.maxAttempts();
            String target = exhausted ? EventTopology.deadLetterQueue(subscription.queue())
                    : EventTopology.retryQueue(subscription.queue());
            forward(channel, message, target, attempt + 1, failure.getClass().getSimpleName());
            channel.basicAck(tag, false);
            if (exhausted) {
                log.error("{}: event {} failed {} times - sent to the DLQ", subscription.queue(), eventId, attempt,
                        failure);
            } else {
                log.warn("{}: event {} failed (attempt {}), retry in {}: {}", subscription.queue(), eventId, attempt,
                        subscription.retryDelay(), failure.getClass().getSimpleName());
            }
        } finally {
            clearContext();
        }
    }

    /** Re-publishes the original bytes and properties through the default exchange, straight to {@code queue}. */
    private static void forward(Channel channel, Message message, String queue, int attempt, String failure)
            throws java.io.IOException {
        var props = message.getMessageProperties();
        Map<String, Object> headers = new HashMap<>(props.getHeaders());
        headers.put(EventTopology.HEADER_ATTEMPT, attempt);
        headers.put(EventTopology.HEADER_FAILURE, failure);
        AMQP.BasicProperties amqp = new AMQP.BasicProperties.Builder()
                .messageId(props.getMessageId()).type(props.getType()).contentType(props.getContentType())
                .contentEncoding(props.getContentEncoding()).deliveryMode(2).timestamp(props.getTimestamp())
                .headers(headers).build();
        channel.basicPublish("", queue, amqp, message.getBody());
    }

    private static void enterContext(Message message, UUID eventId) {
        Map<String, Object> headers = message.getMessageProperties().getHeaders();
        Object tenant = headers.get(EventTopology.HEADER_TENANT);
        Object actor = headers.get(EventTopology.HEADER_ACTOR);
        if (tenant != null) {
            TenantContext.enter(UUID.fromString(tenant.toString()));
        }
        if (actor != null) {
            CurrentPrincipalHolder.set(new AuthenticatedPrincipal(UUID.fromString(actor.toString())));
            MDC.put("user_id", actor.toString());
        }
        MDC.put("event_id", eventId.toString());
    }

    private static void clearContext() {
        TenantContext.clear();
        CurrentPrincipalHolder.clear();
        MDC.remove("user_id");
        MDC.remove("event_id");
    }
}
