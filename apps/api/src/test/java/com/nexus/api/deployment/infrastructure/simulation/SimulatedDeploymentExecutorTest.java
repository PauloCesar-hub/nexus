package com.nexus.api.deployment.infrastructure.simulation;

import static org.assertj.core.api.Assertions.assertThat;

import com.nexus.api.deployment.domain.model.DeploymentStep;
import org.junit.jupiter.api.Test;

class SimulatedDeploymentExecutorTest {

    @Test
    void everyStepSucceedsUnlessTheBuildMetadataSaysOtherwise() {
        for (DeploymentStep step : DeploymentStep.values()) {
            assertThat(SimulatedDeploymentExecutor.failsAt("1.4.2", step)).isFalse();
            assertThat(SimulatedDeploymentExecutor.failsAt("1.4.2+build.7", step)).isFalse();
        }
        assertThat(SimulatedDeploymentExecutor.failsAt("1.4.2+fail-verify", DeploymentStep.VERIFY)).isTrue();
        assertThat(SimulatedDeploymentExecutor.failsAt("1.4.2+fail-verify", DeploymentStep.DEPLOY)).isFalse();
        assertThat(SimulatedDeploymentExecutor.failsAt("1.0+fail-deploy.fail-rollback", DeploymentStep.DEPLOY)).isTrue();
        assertThat(SimulatedDeploymentExecutor.failsAt("1.0+fail-deploy.fail-rollback", DeploymentStep.ROLLBACK))
                .isTrue();
        assertThat(SimulatedDeploymentExecutor.failsAt("fail-build", DeploymentStep.BUILD))
                .as("only in the build metadata").isFalse();
        assertThat(SimulatedDeploymentExecutor.failsAt("1.0+fail-buildx", DeploymentStep.BUILD))
                .as("whole identifiers only").isFalse();
    }
}
