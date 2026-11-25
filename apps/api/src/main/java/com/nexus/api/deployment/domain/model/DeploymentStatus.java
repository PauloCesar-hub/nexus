package com.nexus.api.deployment.domain.model;

/** Where a deployment is (ADR-039). Moves only through {@link DeploymentTransitions}. */
public enum DeploymentStatus {
    QUEUED,
    BUILDING,
    TESTING,
    DEPLOYING,
    VERIFYING,
    ROLLING_BACK,
    SUCCEEDED,
    FAILED,
    ROLLED_BACK,
    ROLLBACK_FAILED,
    CANCELLED;

    public boolean isTerminal() {
        return switch (this) {
            case SUCCEEDED, FAILED, ROLLED_BACK, ROLLBACK_FAILED, CANCELLED -> true;
            default -> false;
        };
    }
}
