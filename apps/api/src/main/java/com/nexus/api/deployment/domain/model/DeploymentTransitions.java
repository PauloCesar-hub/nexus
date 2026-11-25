package com.nexus.api.deployment.domain.model;

import java.util.Optional;

/**
 * THE deployment state machine (ROADMAP 8.2, ADR-039) - the only place that
 * knows it, like {@code IssueStatusTransitions} for issues (ADR-015).
 *
 * <pre>
 * QUEUED -> BUILDING -BUILD-> TESTING -TEST-> DEPLOYING -DEPLOY-> VERIFYING -VERIFY-> SUCCEEDED
 *              |                 |                 |                    |
 *              +---- FAILED <----+                 +--> ROLLING_BACK <--+   (or FAILED: nothing to roll back to)
 *                                                          -ROLLBACK-> ROLLED_BACK | ROLLBACK_FAILED
 * any non-terminal status -> CANCELLED (by a person)
 * </pre>
 */
public final class DeploymentTransitions {

    private DeploymentTransitions() {
    }

    /** The step that runs in {@code status}; empty for QUEUED (it only starts) and terminal statuses. */
    public static Optional<DeploymentStep> stepOf(DeploymentStatus status) {
        return Optional.ofNullable(switch (status) {
            case BUILDING -> DeploymentStep.BUILD;
            case TESTING -> DeploymentStep.TEST;
            case DEPLOYING -> DeploymentStep.DEPLOY;
            case VERIFYING -> DeploymentStep.VERIFY;
            case ROLLING_BACK -> DeploymentStep.ROLLBACK;
            default -> null;
        });
    }

    /** Next status after {@code status}'s step succeeded (QUEUED: after starting). */
    public static DeploymentStatus onSuccess(DeploymentStatus status) {
        return switch (status) {
            case QUEUED -> DeploymentStatus.BUILDING;
            case BUILDING -> DeploymentStatus.TESTING;
            case TESTING -> DeploymentStatus.DEPLOYING;
            case DEPLOYING -> DeploymentStatus.VERIFYING;
            case VERIFYING -> DeploymentStatus.SUCCEEDED;
            case ROLLING_BACK -> DeploymentStatus.ROLLED_BACK;
            default -> throw new IllegalStateException("no step runs in " + status);
        };
    }

    /** Next status after {@code status}'s step failed. */
    public static DeploymentStatus onFailure(DeploymentStatus status, boolean hasRollbackTarget) {
        DeploymentStep step = stepOf(status).orElseThrow(() -> new IllegalStateException("no step runs in " + status));
        if (step == DeploymentStep.ROLLBACK) {
            return DeploymentStatus.ROLLBACK_FAILED;
        }
        return step.touchesEnvironment() && hasRollbackTarget ? DeploymentStatus.ROLLING_BACK : DeploymentStatus.FAILED;
    }

    public static boolean canCancel(DeploymentStatus status) {
        return !status.isTerminal();
    }
}
