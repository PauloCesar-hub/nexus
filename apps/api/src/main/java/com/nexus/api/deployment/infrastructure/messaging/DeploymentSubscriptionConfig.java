package com.nexus.api.deployment.infrastructure.messaging;

import com.nexus.api.deployment.application.service.DeploymentRunner;
import com.nexus.api.shared.infrastructure.messaging.EventSubscription;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * With messaging on, the deployment worker is fed from RabbitMQ: command ->
 * outbox -> exchange -> {@value #QUEUE} -> {@link DeploymentRunner} on a worker
 * instance (ADR-027/030/039). With it off, the outbox relay calls the runner
 * locally - a consumer is local OR remote, never both.
 *
 * <p>Retries: an executor that THROWS (could not find out) is retried 5 times,
 * 10 s apart, then dead-lettered; the deployment then stays in its status
 * until someone cancels it (the escape hatch, ADR-039).
 */
@Configuration
@ConditionalOnProperty(name = "nexus.messaging.enabled", havingValue = "true")
public class DeploymentSubscriptionConfig {

    public static final String QUEUE = "nexus.deployments";

    @Bean
    EventSubscription deploymentSubscription(DeploymentRunner runner) {
        return new EventSubscription(QUEUE, List.of("deployment.DeploymentRequested",
                "deployment.DeploymentStatusChanged"), runner, 5, Duration.ofSeconds(10));
    }
}
