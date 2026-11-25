package com.nexus.api.deployment.domain.model;

/** The work done in a status (ADR-039). DEPLOY and VERIFY touch the environment; BUILD and TEST do not. */
public enum DeploymentStep {
    BUILD,
    TEST,
    DEPLOY,
    VERIFY,
    ROLLBACK;

    /** A failure here may have left the environment half-changed: roll back if there is something to roll back to. */
    public boolean touchesEnvironment() {
        return this == DEPLOY || this == VERIFY;
    }
}
