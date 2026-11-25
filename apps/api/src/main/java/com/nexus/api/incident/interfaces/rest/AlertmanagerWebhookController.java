package com.nexus.api.incident.interfaces.rest;

import com.nexus.api.incident.application.service.AlertIngestionService;
import com.nexus.api.shared.interfaces.rest.ProblemResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * Alertmanager -> incidents (ROADMAP 9.4, ADR-047). PUBLIC in the JWT sense
 * (PublicEndpoints, pinned by DenyByDefaultIntegrationTest): Alertmanager is not
 * a user. Its credential is a dedicated token in its own scheme ({@code Authorization: NexusWebhook <token>})
 * ({@code nexus.alerting.webhook-token}), compared in constant time; with no
 * token configured the endpoint does not exist (404), so a default deployment
 * exposes nothing. The only exception to "every controller method calls
 * CurrentPrincipalHolder.require() first" - there is no principal.
 */
@RestController
public class AlertmanagerWebhookController {

    /**
     * Its OWN scheme, not "Bearer": JwtAuthenticationFilter validates every Bearer credential as a JWT
     * (and would 401 this one first). Alertmanager sets it with http_config.authorization.type.
     */
    static final String SCHEME = "NexusWebhook ";

    private final AlertIngestionService alerts;
    private final byte[] token;

    public AlertmanagerWebhookController(AlertIngestionService alerts,
                                         @Value("${nexus.alerting.webhook-token:}") String token) {
        this.alerts = alerts;
        this.token = token.isBlank() ? null : token.getBytes(StandardCharsets.UTF_8);
    }

    @PostMapping("/integrations/alertmanager")
    public ResponseEntity<Map<String, Object>> receive(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestBody AlertmanagerWebhook webhook) {
        if (token == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(ProblemResponse.of(HttpStatus.NOT_FOUND, "not_found", "Not found."));
        }
        if (!authorized(authorization)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(ProblemResponse.of(HttpStatus.UNAUTHORIZED, "invalid_token", "Invalid webhook token."));
        }
        List<AlertIngestionService.Alert> received = webhook.alerts() == null ? List.of() : webhook.alerts().stream()
                .map(a -> new AlertIngestionService.Alert(a.status(), a.fingerprint(), a.labels(), a.annotations()))
                .toList();
        List<Map<String, Object>> results = alerts.ingest(received).stream()
                .map(o -> {
                    Map<String, Object> m = new java.util.LinkedHashMap<>();
                    m.put("fingerprint", o.fingerprint());
                    m.put("incidentId", o.incidentId());
                    m.put("action", o.action());
                    return m;
                }).toList();
        return ResponseEntity.ok(Map.of("results", results));
    }

    /** Constant time: the comparison must not reveal how much of a guessed token was right. */
    private boolean authorized(String authorization) {
        if (authorization == null || !authorization.startsWith(SCHEME)) {
            return false;
        }
        byte[] presented = authorization.substring(SCHEME.length()).trim().getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(presented, token);
    }
}
