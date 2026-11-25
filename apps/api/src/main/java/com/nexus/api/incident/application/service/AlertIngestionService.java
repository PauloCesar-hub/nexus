package com.nexus.api.incident.application.service;

import com.nexus.api.incident.domain.model.Incident;
import com.nexus.api.incident.domain.model.IncidentSeverity;
import com.nexus.api.incident.domain.repository.IncidentRepository;
import com.nexus.api.project.application.service.ProjectAccessService;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Prometheus alerts in, incidents out (ROADMAP 9.4, ADR-047). Alertmanager
 * delivers platform alerts (error ratio, latency, dead letters...); they open
 * incidents in the configured OPERATIONS project - platform alerts belong to
 * whoever runs Nexus, never to a customer tenant.
 *
 * <ul>
 *   <li>firing: opens an incident, unless this alert (fingerprint) already has an
 *       unresolved one - Alertmanager re-sends every repeat_interval;</li>
 *   <li>resolved: a NOTE on that incident. People resolve incidents (ADR-040):
 *       "the metric recovered" is evidence, not a decision;</li>
 *   <li>deliveries serialize on the operations project's row lock
 *       ({@code lockActive}), so two concurrent deliveries of one alert open ONE
 *       incident; uq_incidents_unresolved_alert is the safety net.</li>
 * </ul>
 */
@Service
public class AlertIngestionService {

    public static final int MAX_ALERTS = 100;
    private static final Pattern FINGERPRINT = Pattern.compile("^[0-9a-f]{1,64}$");

    /** One alert of an Alertmanager webhook (labels/annotations as Alertmanager sends them). */
    public record Alert(String status, String fingerprint, Map<String, String> labels, Map<String, String> annotations) {
    }

    /** OPENED, ALREADY_OPEN, NOTED_RESOLVED, IGNORED (resolved with nothing open, malformed, archived project). */
    public record Outcome(String fingerprint, UUID incidentId, String action) {
    }

    private final ProjectAccessService projects;
    private final IncidentRepository incidents;
    private final IncidentService incidentService;
    private final UUID organizationId;
    private final UUID projectId;

    public AlertIngestionService(ProjectAccessService projects, IncidentRepository incidents,
                                 IncidentService incidentService,
                                 @Value("${nexus.alerting.organization-id:}") String organizationId,
                                 @Value("${nexus.alerting.project-id:}") String projectId) {
        this.projects = projects;
        this.incidents = incidents;
        this.incidentService = incidentService;
        this.organizationId = organizationId.isBlank() ? null : UUID.fromString(organizationId.trim());
        this.projectId = projectId.isBlank() ? null : UUID.fromString(projectId.trim());
    }

    @Transactional
    public List<Outcome> ingest(List<Alert> alerts) {
        if (organizationId == null || projectId == null || !projects.isInOrganization(projectId, organizationId)) {
            throw new AlertingNotConfiguredException();
        }
        if (alerts.size() > MAX_ALERTS) {
            throw new com.nexus.api.shared.domain.DomainValidationException(
                    "At most " + MAX_ALERTS + " alerts per delivery.");
        }
        // Locks the project row until commit: concurrent deliveries serialize here (the dedupe below cannot
        // race), and an archived operations project records nothing.
        boolean active = projects.lockActive(projectId);
        List<Outcome> outcomes = new ArrayList<>();
        for (Alert alert : alerts) {
            String fingerprint = alert.fingerprint() == null ? "" : alert.fingerprint().trim();
            if (!active || !FINGERPRINT.matcher(fingerprint).matches()) {
                outcomes.add(new Outcome(fingerprint, null, "IGNORED"));
                continue;
            }
            Optional<Incident> open = incidents.findUnresolvedByAlert(organizationId, fingerprint);
            if ("resolved".equals(alert.status())) {
                outcomes.add(open.map(i -> {
                    incidentService.addAutomationNote(projectId, i.id(), "The alert resolved at the source "
                            + "(Alertmanager). Resolve this incident once the cause is confirmed.");
                    return new Outcome(fingerprint, i.id(), "NOTED_RESOLVED");
                }).orElse(new Outcome(fingerprint, null, "IGNORED")));
            } else if (open.isPresent()) {
                outcomes.add(new Outcome(fingerprint, open.get().id(), "ALREADY_OPEN"));
            } else {
                Instant now = Instant.now();
                Incident incident = incidents.insert(Incident.fromAlert(organizationId, projectId,
                        incidents.nextNumber(organizationId), title(alert), severity(alert), fingerprint, now));
                incidentService.opened(incident, null, null, now);
                outcomes.add(new Outcome(fingerprint, incident.id(), "OPENED"));
            }
        }
        return outcomes;
    }

    /** {@code severity} label: critical -> SEV1, high -> SEV2, warning -> SEV3, anything else -> SEV4. */
    static IncidentSeverity severity(Alert alert) {
        String raw = alert.labels() == null ? "" : alert.labels().getOrDefault("severity", "");
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "critical" -> IncidentSeverity.SEV1;
            case "high" -> IncidentSeverity.SEV2;
            case "warning" -> IncidentSeverity.SEV3;
            default -> IncidentSeverity.SEV4;
        };
    }

    /** "<alertname>: <summary>", at most 200 characters (the incident title limit). */
    static String title(Alert alert) {
        String name = alert.labels() == null ? null : alert.labels().get("alertname");
        String summary = alert.annotations() == null ? null : alert.annotations().get("summary");
        String title = (name == null || name.isBlank() ? "Alert" : name.trim())
                + (summary == null || summary.isBlank() ? "" : ": " + summary.trim());
        return title.length() <= 200 ? title : title.substring(0, 199) + "…";
    }
}
