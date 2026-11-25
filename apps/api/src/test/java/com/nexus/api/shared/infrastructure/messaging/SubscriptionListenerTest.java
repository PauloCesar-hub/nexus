package com.nexus.api.shared.infrastructure.messaging;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.nexus.api.shared.application.event.IntegrationEventConsumer;
import com.nexus.api.shared.infrastructure.idempotency.ProcessedEvents;
import com.nexus.api.shared.infrastructure.outbox.IntegrationEventTypes;
import com.rabbitmq.client.Channel;
import com.rabbitmq.client.Connection;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.transaction.support.TransactionTemplate;

class SubscriptionListenerTest {

    @Test
    void forwardingTimeoutRequeuesOriginalInsteadOfAcknowledgingIt() throws Exception {
        Channel delivery = mock(Channel.class);
        Channel publisher = mock(Channel.class);
        Connection connection = mock(Connection.class);
        when(delivery.getConnection()).thenReturn(connection);
        when(delivery.isOpen()).thenReturn(true);
        when(connection.createChannel()).thenReturn(publisher);
        org.mockito.Mockito.doThrow(new TimeoutException("no confirm")).when(publisher).waitForConfirmsOrDie(5_000);

        EventSubscription subscription = new EventSubscription("probe", List.of("issue.IssueCreated"),
                mock(IntegrationEventConsumer.class), 3, Duration.ofMillis(200));
        SubscriptionListener listener = new SubscriptionListener(subscription, mock(IntegrationEventTypes.class),
                mock(TransactionTemplate.class), mock(ProcessedEvents.class), io.micrometer.observation.ObservationRegistry.NOOP);
        MessageProperties properties = new MessageProperties();
        properties.setDeliveryTag(7L);
        listener.onMessage(new Message(new byte[0], properties), delivery);

        verify(publisher).basicPublish(eq(""), eq("probe.dlq"), eq(true), any(), any(byte[].class));
        verify(delivery).basicNack(7L, false, true);
        verify(delivery, never()).basicAck(7L, false);
    }
}
