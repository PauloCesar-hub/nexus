package com.nexus.api.shared.infrastructure.messaging;

import com.nexus.api.shared.config.RuntimeRoles;
import com.nexus.api.shared.infrastructure.idempotency.ProcessedEvents;
import com.nexus.api.shared.infrastructure.outbox.IntegrationEventTypes;
import java.util.ArrayList;
import java.util.List;
import org.springframework.amqp.core.AcknowledgeMode;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarable;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.listener.SimpleMessageListenerContainer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.SmartLifecycle;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Broker wiring (ROADMAP 5.2, ADR-027), only with {@code nexus.messaging.enabled=true}:
 * the topic exchange, and per {@link EventSubscription} its queue, retry queue
 * and DLQ (all durable, declared by Spring's RabbitAdmin on connect) plus a
 * manual-ack listener container.
 */
@Configuration
@ConditionalOnProperty(name = "nexus.messaging.enabled", havingValue = "true")
public class MessagingConfig {

    @Bean
    TopicExchange eventsExchange() {
        return new TopicExchange(EventTopology.EXCHANGE, true, false);
    }

    @Bean
    EventBroker rabbitEventBroker(RabbitTemplate rabbit) {
        return new RabbitEventBroker(rabbit);
    }

    @Bean
    Declarables subscriptionTopology(List<EventSubscription> subscriptions, TopicExchange eventsExchange) {
        List<Declarable> declarables = new ArrayList<>();
        for (EventSubscription s : subscriptions) {
            Queue main = QueueBuilder.durable(s.queue()).build();
            declarables.add(main);
            // The pre-ADR-066 fixed-delay queue, kept for the previous release (expand/contract).
            declarables.add(QueueBuilder.durable(EventTopology.retryQueue(s.queue()))
                    .ttl((int) s.retryDelay().toMillis())
                    .deadLetterExchange("")              // default exchange...
                    .deadLetterRoutingKey(s.queue())     // ...straight back to the main queue
                    .build());
            // Exponential backoff (ADR-066): one queue per delay, each dead-lettering back to the main queue.
            for (java.time.Duration delay : s.retryTiers()) {
                declarables.add(QueueBuilder.durable(EventTopology.retryQueue(s.queue(), delay))
                        .ttl((int) delay.toMillis())
                        .deadLetterExchange("")
                        .deadLetterRoutingKey(s.queue())
                        .build());
            }
            declarables.add(QueueBuilder.durable(EventTopology.deadLetterQueue(s.queue())).build());
            for (String key : s.bindingKeys()) {
                Binding binding = BindingBuilder.bind(main).to(eventsExchange).with(key);
                declarables.add(binding);
            }
        }
        return new Declarables(declarables);
    }

    /** One manual-ack container per subscription; started with the context, unless auto-startup is off (tests). */
    @Bean
    SmartLifecycle subscriptionContainers(List<EventSubscription> subscriptions, ConnectionFactory connectionFactory,
                                          IntegrationEventTypes types, TransactionTemplate transactions,
                                          ProcessedEvents processedEvents,
                                          org.springframework.beans.factory.ObjectProvider<io.micrometer.observation.ObservationRegistry> observations,
                                          RuntimeRoles roles,
                                          @Value("${spring.rabbitmq.listener.simple.auto-startup:true}") boolean autoStart) {
        List<SimpleMessageListenerContainer> containers = new ArrayList<>();
        for (EventSubscription s : subscriptions) {
            SimpleMessageListenerContainer container = new SimpleMessageListenerContainer(connectionFactory);
            container.setQueueNames(s.queue());
            container.setAcknowledgeMode(AcknowledgeMode.MANUAL);
            container.setPrefetchCount(10);
            container.setDefaultRequeueRejected(false);
            container.setMessageListener(new SubscriptionListener(s, types, transactions, processedEvents,
                    observations.getIfAvailable(() -> io.micrometer.observation.ObservationRegistry.NOOP)));
            container.afterPropertiesSet();
            containers.add(container);
        }
        return new SmartLifecycle() {
            private volatile boolean running;

            @Override
            public void start() {
                containers.forEach(SimpleMessageListenerContainer::start);
                running = true;
            }

            @Override
            public void stop() {
                containers.forEach(SimpleMessageListenerContainer::stop);
                running = false;
            }

            @Override
            public boolean isRunning() {
                return running;
            }

            @Override
            public boolean isAutoStartup() {
                return autoStart && roles.worker();   // only worker instances consume (ADR-030)
            }
        };
    }
}
