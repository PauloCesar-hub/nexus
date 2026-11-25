package com.nexus.api.deployment.application.service;

import com.nexus.api.deployment.domain.model.DeploymentStep;

/**
 * Does the actual work of a step (ADR-039). 8.2 ships a simulated one; real
 * integrations (CI, Kubernetes...) implement this later.
 *
 * <p>Contract:
 * <ul>
 *   <li>Return {@code true}/{@code false}: the step succeeded / FAILED (a
 *       definitive answer: the build broke, the health check said no).</li>
 *   <li>Throw: could not find out (network, executor down). The delivery is
 *       retried - so a step may run more than once: it must be idempotent,
 *       keyed by {@code (deploymentId, step)}.</li>
 *   <li>It runs inside the worker's transaction: fine for a fast executor.
 *       A long-running one must START work here and report back later
 *       (a callback moves the state) - not block a database connection.</li>
 * </ul>
 */
public interface DeploymentExecutor {

    boolean execute(DeploymentStep step, DeploymentTask task);
}
