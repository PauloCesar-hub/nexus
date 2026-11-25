package com.nexus.api.incident.application.service;

/**
 * 503 alerting_not_configured: the webhook is authenticated but no valid operations project is
 * configured (nexus.alerting.organization-id / project-id). 503 on purpose: Alertmanager retries,
 * so alerts are not lost while an operator fixes the configuration.
 */
public class AlertingNotConfiguredException extends RuntimeException {

    public AlertingNotConfiguredException() {
        super("Alert ingestion is not configured.");
    }
}
