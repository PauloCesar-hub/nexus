package com.nexus.api.deployment.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.nexus.api.deployment.application.event.DeploymentRequested;
import com.nexus.api.deployment.application.event.DeploymentStatusChanged;
import com.nexus.api.deployment.domain.model.Deployment;
import com.nexus.api.deployment.domain.model.DeploymentStatus;
import com.nexus.api.deployment.domain.model.DeploymentStep;
import com.nexus.api.deployment.domain.model.Environment;
import com.nexus.api.deployment.domain.model.EnvironmentTier;
import com.nexus.api.deployment.domain.repository.DeploymentRepository;
import com.nexus.api.deployment.domain.repository.EnvironmentRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.lang.reflect.Field;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

/** ADR-039: one step per delivery, decided from CURRENT state. */
class DeploymentRunnerTest {

    private final DeploymentRepository deployments = mock(DeploymentRepository.class);
    private final EnvironmentRepository environments = mock(EnvironmentRepository.class);
    private final DeploymentExecutor executor = mock(DeploymentExecutor.class);
    private final List<Object> published = new ArrayList<>();
    private final ApplicationEventPublisher events = published::add;
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final DeploymentRunner runner = new DeploymentRunner(deployments, environments, executor, events, meters);

    private final UUID org = UUID.randomUUID();
    private final UUID project = UUID.randomUUID();
    private Environment environment;

    @BeforeEach
    void setUp() {
        environment = Environment.create(org, project, "prod", EnvironmentTier.PRODUCTION, Instant.now());
        when(environments.findById(environment.id())).thenReturn(Optional.of(environment));
        when(deployments.transition(any(), any(), any(), any(), any(), any())).thenReturn(true);
    }

    private Deployment deployment(DeploymentStatus status, String release) throws Exception {
        Deployment d = Deployment.request(org, project, environment.id(), release, UUID.randomUUID(), Instant.now());
        Field field = Deployment.class.getDeclaredField("status");
        field.setAccessible(true);
        field.set(d, status);
        when(deployments.findById(d.id())).thenReturn(Optional.of(d));
        return d;
    }

    private DeploymentStatusChanged reached(Deployment d, DeploymentStatus to) {
        return new DeploymentStatusChanged(org, project, environment.id(), d.id(), null, to, null, Instant.now());
    }

    private DeploymentStatusChanged onlyPublished() {
        assertThat(published).hasSize(1);
        return (DeploymentStatusChanged) published.get(0);
    }

    @Test
    void aRequestStartsTheDeploymentWithoutRunningAnything() throws Exception {
        Deployment d = deployment(DeploymentStatus.QUEUED, "1.0");
        runner.consume(new DeploymentRequested(org, project, environment.id(), d.id(), Instant.now()), UUID.randomUUID());
        verify(deployments).transition(eq(d.id()), eq(DeploymentStatus.QUEUED), eq(DeploymentStatus.BUILDING),
                isNull(), isNull(), any());
        verifyNoInteractions(executor);
        assertThat(onlyPublished().to()).isEqualTo(DeploymentStatus.BUILDING);
    }

    @Test
    void aStepThatSucceedsMovesToTheNextStatusAndAnnouncesIt() throws Exception {
        Deployment d = deployment(DeploymentStatus.TESTING, "1.0");
        when(executor.execute(eq(DeploymentStep.TEST), any())).thenReturn(true);
        runner.consume(reached(d, DeploymentStatus.TESTING), UUID.randomUUID());
        DeploymentStatusChanged next = onlyPublished();
        assertThat(next.from()).isEqualTo(DeploymentStatus.TESTING);
        assertThat(next.to()).isEqualTo(DeploymentStatus.DEPLOYING);
        assertThat(next.failedStep()).isNull();
    }

    @Test
    void aStaleOrDuplicateEventDoesNothing() throws Exception {
        Deployment d = deployment(DeploymentStatus.DEPLOYING, "1.0");
        runner.consume(reached(d, DeploymentStatus.TESTING), UUID.randomUUID());   // it moved on already
        runner.consume(new DeploymentRequested(org, project, environment.id(), d.id(), Instant.now()), UUID.randomUUID());
        verifyNoInteractions(executor);
        verify(deployments, never()).transition(any(), any(), any(), any(), any(), any());
        assertThat(published).isEmpty();
    }

    @Test
    void aCancelledDeploymentIsLeftAlone() throws Exception {
        Deployment d = deployment(DeploymentStatus.CANCELLED, "1.0");
        runner.consume(reached(d, DeploymentStatus.CANCELLED), UUID.randomUUID());
        verifyNoInteractions(executor);
        assertThat(published).isEmpty();
    }

    @Test
    void aBuildFailureFailsWithoutLookingForARollbackTarget() throws Exception {
        Deployment d = deployment(DeploymentStatus.BUILDING, "1.0");
        when(executor.execute(eq(DeploymentStep.BUILD), any())).thenReturn(false);
        runner.consume(reached(d, DeploymentStatus.BUILDING), UUID.randomUUID());
        verify(deployments, never()).lastSucceeded(any(), any());
        assertThat(onlyPublished().to()).isEqualTo(DeploymentStatus.FAILED);
        assertThat(onlyPublished().failedStep()).isEqualTo(DeploymentStep.BUILD);
        assertThat(meters.counter("nexus.deployments.finished", "status", "FAILED").count()).isEqualTo(1);
    }

    @Test
    void aVerifyFailureRollsBackToTheLastSuccessfulDeployment() throws Exception {
        Deployment previous = deployment(DeploymentStatus.SUCCEEDED, "1.0");
        Deployment d = deployment(DeploymentStatus.VERIFYING, "1.1");
        when(executor.execute(eq(DeploymentStep.VERIFY), any())).thenReturn(false);
        when(deployments.lastSucceeded(environment.id(), d.id())).thenReturn(Optional.of(previous));
        runner.consume(reached(d, DeploymentStatus.VERIFYING), UUID.randomUUID());
        verify(deployments).transition(eq(d.id()), eq(DeploymentStatus.VERIFYING), eq(DeploymentStatus.ROLLING_BACK),
                eq(DeploymentStep.VERIFY), eq(previous.id()), any());
        assertThat(onlyPublished().to()).isEqualTo(DeploymentStatus.ROLLING_BACK);
    }

    @Test
    void aDeployFailureWithNothingToRollBackToFails() throws Exception {
        Deployment d = deployment(DeploymentStatus.DEPLOYING, "1.1");
        when(executor.execute(eq(DeploymentStep.DEPLOY), any())).thenReturn(false);
        when(deployments.lastSucceeded(environment.id(), d.id())).thenReturn(Optional.empty());
        runner.consume(reached(d, DeploymentStatus.DEPLOYING), UUID.randomUUID());
        assertThat(onlyPublished().to()).isEqualTo(DeploymentStatus.FAILED);
    }

    @Test
    void theRollbackStepIsToldWhichReleaseToRestore() throws Exception {
        Deployment previous = deployment(DeploymentStatus.SUCCEEDED, "1.0");
        Deployment d = deployment(DeploymentStatus.ROLLING_BACK, "1.1");
        Field target = Deployment.class.getDeclaredField("rollbackTargetId");
        target.setAccessible(true);
        target.set(d, previous.id());
        when(executor.execute(eq(DeploymentStep.ROLLBACK), any())).thenAnswer(inv -> {
            DeploymentTask task = inv.getArgument(1);
            assertThat(task.release()).isEqualTo("1.1");
            assertThat(task.rollbackRelease()).isEqualTo("1.0");
            assertThat(task.tier()).isEqualTo(EnvironmentTier.PRODUCTION);
            return true;
        });
        runner.consume(reached(d, DeploymentStatus.ROLLING_BACK), UUID.randomUUID());
        assertThat(onlyPublished().to()).isEqualTo(DeploymentStatus.ROLLED_BACK);
    }

    @Test
    void losingTheRaceToACancelPublishesNothing() throws Exception {
        Deployment d = deployment(DeploymentStatus.BUILDING, "1.0");
        when(executor.execute(any(), any())).thenReturn(true);
        when(deployments.transition(any(), any(), any(), any(), any(), any())).thenReturn(false);
        runner.consume(reached(d, DeploymentStatus.BUILDING), UUID.randomUUID());
        assertThat(published).isEmpty();
        assertThat(meters.find("nexus.deployments.finished").counters()).isEmpty();
    }

    @Test
    void anExecutorThatThrowsIsRetriedNotRecordedAsAFailure() throws Exception {
        Deployment d = deployment(DeploymentStatus.DEPLOYING, "1.0");
        when(executor.execute(any(), any())).thenThrow(new IllegalStateException("executor unreachable"));
        assertThatThrownBy(
                () -> runner.consume(reached(d, DeploymentStatus.DEPLOYING), UUID.randomUUID()))
                .isInstanceOf(IllegalStateException.class);
        verify(deployments, never()).transition(any(), any(), any(), any(), any(), any());
        assertThat(published).isEmpty();
    }
}
