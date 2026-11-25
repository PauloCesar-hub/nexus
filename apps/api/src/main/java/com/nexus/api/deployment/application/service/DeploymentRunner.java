package com.nexus.api.deployment.application.service;

import com.nexus.api.deployment.application.event.DeploymentRequested;
import com.nexus.api.deployment.application.event.DeploymentStatusChanged;
import com.nexus.api.deployment.domain.model.Deployment;
import com.nexus.api.deployment.domain.model.DeploymentStatus;
import com.nexus.api.deployment.domain.model.DeploymentStep;
import com.nexus.api.deployment.domain.model.DeploymentTransitions;
import com.nexus.api.deployment.domain.model.Environment;
import com.nexus.api.deployment.domain.repository.DeploymentRepository;
import com.nexus.api.deployment.domain.repository.EnvironmentRepository;
import com.nexus.api.shared.application.event.IntegrationEvent;
import com.nexus.api.shared.application.event.IntegrationEventConsumer;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * The deployment worker (ROADMAP 8.2, ADR-039): ONE step per delivery.
 *
 * <p>Each event says "deployment X reached status S". If X is still in S, the
 * runner executes S's step and, in the SAME transaction as the delivery
 * record (ADR-028), moves X to the next status, writes the timeline and
 * publishes the next event (outbox). So:
 * <ul>
 *   <li>a crash before commit redelivers the event and the step runs again
 *       (executors are idempotent per (deployment, step));</li>
 *   <li>a duplicate or late event finds X elsewhere and does nothing -
 *       decided from CURRENT state, never from event order;</li>
 *   <li>a cancel racing a step: the status-conditioned UPDATE lets exactly
 *       one of them win.</li>
 * </ul>
 * Fed by the outbox relay locally, or by RabbitMQ with messaging on
 * ({@code DeploymentSubscriptionConfig}) - never both.
 */
@Component
public class DeploymentRunner implements IntegrationEventConsumer {

    private static final Logger log = LoggerFactory.getLogger(DeploymentRunner.class);

    private final DeploymentRepository deployments;
    private final EnvironmentRepository environments;
    private final DeploymentExecutor executor;
    private final ApplicationEventPublisher events;
    private final MeterRegistry meters;

    public DeploymentRunner(DeploymentRepository deployments, EnvironmentRepository environments,
                            DeploymentExecutor executor, ApplicationEventPublisher events, MeterRegistry meters) {
        this.deployments = deployments;
        this.environments = environments;
        this.executor = executor;
        this.events = events;
        this.meters = meters;
    }

    @Override
    public Set<Class<? extends IntegrationEvent>> consumes() {
        return Set.of(DeploymentRequested.class, DeploymentStatusChanged.class);
    }

    @Override
    public void consume(IntegrationEvent event, UUID eventId) {
        UUID deploymentId;
        DeploymentStatus reached;
        switch (event) {
            case DeploymentRequested requested -> {
                deploymentId = requested.deploymentId();
                reached = DeploymentStatus.QUEUED;
            }
            case DeploymentStatusChanged changed -> {
                deploymentId = changed.deploymentId();
                reached = DeploymentStatus.valueOf(changed.to());
            }
            default -> throw new IllegalArgumentException("unexpected event " + event.getClass().getSimpleName());
        }
        Optional<Deployment> current = deployments.findById(deploymentId);
        if (current.isEmpty() || current.get().status() != reached || reached.isTerminal()) {
            return;   // moved on (duplicate, late, cancelled) or nothing left to do
        }
        advance(current.get());
    }

    private void advance(Deployment deployment) {
        DeploymentStatus from = deployment.status();
        Optional<DeploymentStep> step = DeploymentTransitions.stepOf(from);
        if (step.isEmpty()) {   // QUEUED: start
            move(deployment, from, DeploymentTransitions.onSuccess(from), null, null);
            return;
        }
        Environment environment = environments.findById(deployment.environmentId()).orElseThrow();
        String rollbackRelease = deployment.rollbackTargetId() == null ? null
                : deployments.findById(deployment.rollbackTargetId()).map(Deployment::release).orElse(null);
        boolean succeeded = executor.execute(step.get(), new DeploymentTask(deployment.id(), deployment.projectId(),
                environment.id(), environment.name(), environment.tier(), deployment.release(), rollbackRelease));
        if (succeeded) {
            move(deployment, from, DeploymentTransitions.onSuccess(from), null, null);
            return;
        }
        UUID rollbackTarget = step.get().touchesEnvironment()
                ? deployments.lastSucceeded(deployment.environmentId(), deployment.id()).map(Deployment::id).orElse(null)
                : null;
        move(deployment, from, DeploymentTransitions.onFailure(from, rollbackTarget != null), step.get(),
                rollbackTarget);
    }

    private void move(Deployment deployment, DeploymentStatus from, DeploymentStatus to, DeploymentStep failedStep,
                      UUID rollbackTarget) {
        Instant now = Instant.now();
        if (!deployments.transition(deployment.id(), from, to, failedStep, rollbackTarget, now)) {
            return;   // someone else moved it (cancel): their change stands, ours is dropped
        }
        events.publishEvent(new DeploymentStatusChanged(deployment.organizationId(), deployment.projectId(),
                deployment.environmentId(), deployment.id(), from.name(), to.name(),
                failedStep == null ? null : failedStep.name(), now));
        if (to.isTerminal()) {
            afterCommit(() -> {
                meters.counter("nexus.deployments.finished", "status", to.name()).increment();
                log.info("deployment {} finished: {}{}", deployment.id(), to,
                        failedStep == null ? "" : " (failed step " + failedStep + ")");
            });
        }
    }

    /** Metrics and logs only for what really committed. */
    private static void afterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }
}
