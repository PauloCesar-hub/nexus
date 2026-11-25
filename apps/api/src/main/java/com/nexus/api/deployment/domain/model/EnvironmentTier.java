package com.nexus.api.deployment.domain.model;

/**
 * What an environment is for (ADR-038). Drives policy later (8.2: e.g. which
 * deployments need a health check, 8.3: incident severity) - never the name,
 * which is free-form ("prod-eu", "qa-2").
 */
public enum EnvironmentTier {
    DEVELOPMENT,
    STAGING,
    PRODUCTION
}
