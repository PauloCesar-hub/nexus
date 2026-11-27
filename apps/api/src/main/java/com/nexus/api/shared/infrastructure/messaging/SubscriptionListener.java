package com.nexus.api.shared.infrastructure.messaging;

import com.nexus.api.shared.application.event.IntegrationEvent;
import com.nexus.api.shared.infrastructure.idempotency.ProcessedEvents;
import com.nexus.api.shared.infrastructure.outbox.IntegrationEventTypes;
import com.nexus.api.shared.security.AuthenticatedPrincipal;
import com.nexus.api.shared.security.CurrentPrincipalHolder;
import com.nexus.api.shared.security.TenantContext;
import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.Channel;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import com.nexus.api.shared.security.RequestContextTags;
import com.nexus.api.shared.infrastructure.observability.EventDeliveryObservation;
import com.nexus.api.shared.infrastructure.observability.TraceParents;
import io.opentelemetry.context.Scope;
import io.micrometer.observation.ObservationRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
 *   <li>Failure: re-published to the retry queue of its delay (exponential
 *       backoff with jitter, ADR-066; the queue's TTL dead-letters it back to
 *       the queue) with the attempt counter + 1, then ack; after
 *       {@code maxAttempts} it goes to {@code <queue>.dlq} instead.</li>
 *   <li>Poison (unknown type, unreadable body): straight to the DLQ - retrying
 *       cannot help.</li>
 * </ul>
 * A crash between re-publish and ack redelivers the original: delivery stays
 * at least once; consumers deduplicate on the message-id (5.3).
 */
final class SubscriptionListener implements ChannelAwareMessageListener {

    private static final Logger log = LoggerFactory.getLogger(SubscriptionListener.class);
    private static final long FORWARD_TIMEOUT_MS = 5_000;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final EventSubscription subscription;
    private final IntegrationEventTypes types;
    private final TransactionTemplate transactions;
    private final ProcessedEvents processedEvents;
    private final ObservationRegistry observations;

    SubscriptionListener(EventSubscription subscription, IntegrationEventTypes types, TransactionTemplate transactions,
                         ProcessedEvents processedEvents, ObservationRegistry observations) {
        this.observations = observations;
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
            if (forwardAndAck(channel, message, EventTopology.deadLetterQueue(subscription.queue()), attempt,
                    "poison: " + poison.getClass().getSimpleName(), null)) {
                log.error("{}: unreadable message {} sent to the DLQ", subscription.queue(),
                        message.getMessageProperties().getMessageId());
            }
            return;
        }
        Object traceParent = message.getMessageProperties().getHeaders().get(TraceParents.HEADER);
        try (Scope parent = TraceParents.resume(traceParent == null ? null : traceParent.toString())) {
            // One span per delivery (9.1), a CHILD of the publishing delivery (9.2), tagged with the
            // event's tenant, actor and id.
            EventDeliveryObservation.of(observations, message.getMessageProperties().getType(), "broker", eventId)
                    .observe(() -> {
                        enterContext(message, eventId);
                        // Duplicate deliveries (crash before ack, outbox re-publish) are skipped here (ADR-028).
                        transactions.executeWithoutResult(status ->
                                processedEvents.consumeOnce(subscription.consumer(), event, eventId));
                    });
            channel.basicAck(tag, false);
        } catch (RuntimeException failure) {
            boolean exhausted = attempt >= subscription.maxAttempts();
            java.time.Duration delay = subscription.retryDelay(attempt);
            String target = exhausted ? EventTopology.deadLetterQueue(subscription.queue())
                    : EventTopology.retryQueue(subscription.queue(), delay);
            // Jitter: up to 25 % sooner than the queue's TTL, so a burst of failures does not come
            // back as one burst (ADR-066). A message expires at the queue's head at the latest.
            Long expiration = exhausted ? null : jittered(delay);
            if (!forwardAndAck(channel, message, target, attempt + 1, failure.getClass().getSimpleName(), expiration)) {
                return;
            }
            if (exhausted) {
                log.error("{}: event {} failed {} times - sent to the DLQ", subscription.queue(), eventId, attempt,
                        failure);
            } else {
                log.warn("{}: event {} failed (attempt {}), retry in at most {}: {}", subscription.queue(), eventId,
                        attempt, delay, failure.getClass().getSimpleName());
            }
        } finally {
            clearContext();
        }
    }

    private boolean forwardAndAck(Channel channel, Message message, String queue, int attempt, String failure,
                                  Long expirationMs)
            throws IOException {
        long tag = message.getMessageProperties().getDeliveryTag();
        try {
            forward(channel, message, queue, attempt, failure, expirationMs);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            if (channel.isOpen()) {
                channel.basicNack(tag, false, true);
            }
            return false;
        } catch (IOException | TimeoutException | RuntimeException unavailable) {
            log.warn("{}: could not forward to {}; retaining original ({})",
                    subscription.queue(), queue, unavailable.getClass().getSimpleName());
            if (channel.isOpen()) {
                try {
                    Thread.sleep(250);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
                if (channel.isOpen()) {
                    channel.basicNack(tag, false, true);
                }
            }
            return false;
        }
        channel.basicAck(tag, false);
        return true;
    }

    /** Re-publishes the original bytes and properties through the default exchange, straight to {@code queue}. */
    static long jittered(java.time.Duration delay) {
        long ms = delay.toMillis();
        return Math.max(1, ms - java.util.concurrent.ThreadLocalRandom.current().nextLong(ms / 4 + 1));
    }

    private static void forward(Channel channel, Message message, String queue, int attempt, String failure,
                                Long expirationMs)
            throws IOException, TimeoutException, InterruptedException {
        var props = message.getMessageProperties();
        Map<String, Object> headers = new HashMap<>(props.getHeaders());
        headers.put(EventTopology.HEADER_ATTEMPT, attempt);
        headers.put(EventTopology.HEADER_FAILURE, failure);
        AMQP.BasicProperties amqp = new AMQP.BasicProperties.Builder()
                .messageId(props.getMessageId()).type(props.getType()).contentType(props.getContentType())
                .contentEncoding(props.getContentEncoding()).deliveryMode(2).timestamp(props.getTimestamp())
                .headers(headers).expiration(expirationMs == null ? null : expirationMs.toString()).build();
        try (Channel publisher = channel.getConnection().createChannel()) {
            if (publisher == null) {
                throw new IOException("No publisher channel available");
            }
            AtomicBoolean returned = new AtomicBoolean();
            publisher.addReturnListener((code, reason, exchange, routingKey, properties, body) -> returned.set(true));
            publisher.confirmSelect();
            publisher.basicPublish("", queue, true, amqp, message.getBody());
            publisher.waitForConfirmsOrDie(FORWARD_TIMEOUT_MS);
            if (returned.get()) {
                throw new IOException("The destination queue did not accept the message");
            }
        }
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
            RequestContextTags.user(UUID.fromString(actor.toString()));
        }
        RequestContextTags.event(eventId);
    }

    private static void clearContext() {
        TenantContext.clear();
        CurrentPrincipalHolder.clear();
        RequestContextTags.clearUserAndEvent();
    }
}
