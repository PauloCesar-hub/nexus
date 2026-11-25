package com.nexus.api.shared.infrastructure.messaging;

import com.nexus.api.shared.infrastructure.observability.TraceParents;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

/**
 * Publishes to {@link EventTopology#EXCHANGE} and waits for the broker's
 * confirm (ADR-027). Persistent messages; {@code message-id} = eventId so
 * consumers can deduplicate (5.3); tenant and caller travel as headers.
 */
public class RabbitEventBroker implements EventBroker {

    private static final long CONFIRM_TIMEOUT_MS = 5_000;

    private final RabbitTemplate rabbit;

    public RabbitEventBroker(RabbitTemplate rabbit) {
        this.rabbit = rabbit;
    }

    @Override
    public void publish(OutboundEvent event) {
        MessageProperties props = new MessageProperties();
        props.setMessageId(event.eventId().toString());
        props.setType(event.type());
        props.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        props.setContentEncoding(StandardCharsets.UTF_8.name());
        props.setDeliveryMode(MessageDeliveryMode.PERSISTENT);
        props.setTimestamp(Date.from(event.occurredAt()));
        if (event.tenantId() != null) {
            props.setHeader(EventTopology.HEADER_TENANT, event.tenantId().toString());
        }
        if (event.actorId() != null) {
            props.setHeader(EventTopology.HEADER_ACTOR, event.actorId().toString());
        }
        String traceParent = TraceParents.current();   // the delivery span: subscribers continue the trace (9.2)
        if (traceParent != null) {
            props.setHeader(TraceParents.HEADER, traceParent);
        }
        Message message = new Message(event.payloadJson().getBytes(StandardCharsets.UTF_8), props);
        try {
            rabbit.invoke(ops -> {
                ops.send(EventTopology.EXCHANGE, event.routingKey(), message);
                ops.waitForConfirmsOrDie(CONFIRM_TIMEOUT_MS);
                return null;
            });
        } catch (AmqpException | IllegalStateException unconfirmed) {
            throw new BrokerUnavailableException("broker did not confirm event " + event.eventId(), unconfirmed);
        }
    }
}
