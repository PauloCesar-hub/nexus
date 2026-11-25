package com.nexus.api.deployment.domain.model;

import static com.nexus.api.deployment.domain.model.DeploymentStatus.BUILDING;
import static com.nexus.api.deployment.domain.model.DeploymentStatus.CANCELLED;
import static com.nexus.api.deployment.domain.model.DeploymentStatus.DEPLOYING;
import static com.nexus.api.deployment.domain.model.DeploymentStatus.FAILED;
import static com.nexus.api.deployment.domain.model.DeploymentStatus.QUEUED;
import static com.nexus.api.deployment.domain.model.DeploymentStatus.ROLLBACK_FAILED;
import static com.nexus.api.deployment.domain.model.DeploymentStatus.ROLLED_BACK;
import static com.nexus.api.deployment.domain.model.DeploymentStatus.ROLLING_BACK;
import static com.nexus.api.deployment.domain.model.DeploymentStatus.SUCCEEDED;
import static com.nexus.api.deployment.domain.model.DeploymentStatus.TESTING;
import static com.nexus.api.deployment.domain.model.DeploymentStatus.VERIFYING;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nexus.api.shared.domain.DomainValidationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

/** ADR-039: the whole state machine, pinned. */
class DeploymentTransitionsTest {

    @Test
    void theHappyPath() {
        assertThat(DeploymentTransitions.stepOf(QUEUED)).isEmpty();
        assertThat(DeploymentTransitions.onSuccess(QUEUED)).isEqualTo(BUILDING);
        assertThat(DeploymentTransitions.onSuccess(BUILDING)).isEqualTo(TESTING);
        assertThat(DeploymentTransitions.onSuccess(TESTING)).isEqualTo(DEPLOYING);
        assertThat(DeploymentTransitions.onSuccess(DEPLOYING)).isEqualTo(VERIFYING);
        assertThat(DeploymentTransitions.onSuccess(VERIFYING)).isEqualTo(SUCCEEDED);
        assertThat(DeploymentTransitions.onSuccess(ROLLING_BACK)).isEqualTo(ROLLED_BACK);
    }

    @Test
    void stepsOfEachStatus() {
        assertThat(DeploymentTransitions.stepOf(BUILDING)).contains(DeploymentStep.BUILD);
        assertThat(DeploymentTransitions.stepOf(TESTING)).contains(DeploymentStep.TEST);
        assertThat(DeploymentTransitions.stepOf(DEPLOYING)).contains(DeploymentStep.DEPLOY);
        assertThat(DeploymentTransitions.stepOf(VERIFYING)).contains(DeploymentStep.VERIFY);
        assertThat(DeploymentTransitions.stepOf(ROLLING_BACK)).contains(DeploymentStep.ROLLBACK);
    }

    @Test
    void failuresBeforeTheEnvironmentWasTouchedNeverRollBack() {
        assertThat(DeploymentTransitions.onFailure(BUILDING, true)).isEqualTo(FAILED);
        assertThat(DeploymentTransitions.onFailure(TESTING, true)).isEqualTo(FAILED);
    }

    @Test
    void failuresThatTouchedTheEnvironmentRollBackWhenThereIsATarget() {
        assertThat(DeploymentTransitions.onFailure(DEPLOYING, true)).isEqualTo(ROLLING_BACK);
        assertThat(DeploymentTransitions.onFailure(VERIFYING, true)).isEqualTo(ROLLING_BACK);
        assertThat(DeploymentTransitions.onFailure(DEPLOYING, false)).isEqualTo(FAILED);
        assertThat(DeploymentTransitions.onFailure(VERIFYING, false)).isEqualTo(FAILED);
        assertThat(DeploymentTransitions.onFailure(ROLLING_BACK, true)).isEqualTo(ROLLBACK_FAILED);
    }

    @ParameterizedTest
    @EnumSource(value = DeploymentStatus.class, names = {"SUCCEEDED", "FAILED", "ROLLED_BACK", "ROLLBACK_FAILED",
            "CANCELLED"})
    void terminalStatusesHaveNoStepAndCannotBeCancelled(DeploymentStatus terminal) {
        assertThat(terminal.isTerminal()).isTrue();
        assertThat(DeploymentTransitions.stepOf(terminal)).isEmpty();
        assertThat(DeploymentTransitions.canCancel(terminal)).isFalse();
        assertThatThrownBy(() -> DeploymentTransitions.onSuccess(terminal)).isInstanceOf(IllegalStateException.class);
    }

    @ParameterizedTest
    @EnumSource(value = DeploymentStatus.class, names = {"QUEUED", "BUILDING", "TESTING", "DEPLOYING", "VERIFYING",
            "ROLLING_BACK"})
    void everyInFlightStatusCanBeCancelled(DeploymentStatus active) {
        assertThat(active.isTerminal()).isFalse();
        assertThat(DeploymentTransitions.canCancel(active)).isTrue();
        assertThat(CANCELLED.isTerminal()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"1.4.2", "a1b2c3d", "2026.11.25-rc1", "1.0.0+build.7", "v2_final"})
    void acceptsReleases(String release) {
        assertThat(Deployment.validRelease(" " + release + " ")).isEqualTo(release);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "-1.0", "+meta", "1.0 beta", "1.0;drop", "rel/1"})
    void rejectsReleases(String release) {
        assertThatThrownBy(() -> Deployment.validRelease(release)).isInstanceOf(DomainValidationException.class);
    }

    @Test
    void rejectsReleasesLongerThan100() {
        assertThat(Deployment.validRelease("x".repeat(100))).hasSize(100);
        assertThatThrownBy(() -> Deployment.validRelease("x".repeat(101))).isInstanceOf(DomainValidationException.class);
    }
}
