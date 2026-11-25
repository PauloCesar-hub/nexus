package com.nexus.api.deployment.infrastructure.simulation;

import com.nexus.api.deployment.application.service.DeploymentExecutor;
import com.nexus.api.deployment.application.service.DeploymentTask;
import com.nexus.api.deployment.domain.model.DeploymentStep;
import java.util.Arrays;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * The executor of ROADMAP 8.2 (ADR-039): nothing is built or deployed. Every
 * step succeeds - unless the release asks otherwise in its semver build
 * metadata: {@code 1.4.2+fail-verify} fails VERIFY, {@code 1.0+fail-deploy.fail-rollback}
 * fails DEPLOY and then the ROLLBACK. Deterministic, so failures and rollbacks
 * can be tested and demonstrated without any test-only hook.
 * Replaced by real integrations via {@code nexus.deployment.executor}.
 */
@Component
@ConditionalOnProperty(name = "nexus.deployment.executor", havingValue = "simulated", matchIfMissing = true)
public class SimulatedDeploymentExecutor implements DeploymentExecutor {

    private static final Logger log = LoggerFactory.getLogger(SimulatedDeploymentExecutor.class);

    @Override
    public boolean execute(DeploymentStep step, DeploymentTask task) {
        boolean fails = failsAt(task.release(), step);
        log.info("simulated {} of deployment {} -> {}", step, task.deploymentId(), fails ? "FAILED" : "ok");
        return !fails;
    }

    static boolean failsAt(String release, DeploymentStep step) {
        int plus = release.indexOf('+');
        if (plus < 0) {
            return false;
        }
        String marker = "fail-" + step.name().toLowerCase(Locale.ROOT);
        return Arrays.asList(release.substring(plus + 1).split("\\.")).contains(marker);
    }
}
