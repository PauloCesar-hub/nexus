package com.nexus.api.incident.interfaces.rest;

import java.util.List;
import java.util.Map;

/** Alertmanager webhook payload (version 4) - only the fields Nexus uses; the rest is ignored. */
public record AlertmanagerWebhook(String status, List<Alert> alerts) {

    public record Alert(String status, Map<String, String> labels, Map<String, String> annotations,
                        String fingerprint) {
    }
}
