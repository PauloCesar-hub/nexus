package com.nexus.api.notification.infrastructure.messaging;

import com.nexus.api.notification.application.service.NotificationConsumer;
import com.nexus.api.shared.infrastructure.messaging.EventSubscription;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * With messaging on, notifications are fed from RabbitMQ (ADR-027/029). With
 * it off, this subscription does not exist and the outbox relay calls the
 * same consumer locally - a consumer is local OR remote, never both.
 */
@Configuration
@ConditionalOnProperty(name = "nexus.messaging.enabled", havingValue = "true")
public class NotificationSubscriptionConfig {

    public static final String QUEUE = "nexus.notifications";

    @Bean
    EventSubscription notificationSubscription(NotificationConsumer consumer) {
        return new EventSubscription(QUEUE, List.of("issue.IssueCreated", "issue.IssueAssigned",
                "issue.IssueStatusChanged", "organization.MemberRemovedFromOrganization"), consumer, 5,
                Duration.ofSeconds(10));
    }
}
