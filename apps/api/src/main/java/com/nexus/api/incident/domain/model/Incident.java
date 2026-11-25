package com.nexus.api.incident.domain.model;

import com.nexus.api.shared.domain.DomainValidationException;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;

/**
 * An incident (ROADMAP 8.3, ADR-040), keyed {@code INCIDENT-n} per
 * organization. Created OPEN; its status then changes ONLY through the
 * repository's version-conditioned UPDATE, checked by {@link IncidentTransitions}
 * (ADR-002) - two responders acting at once must not overwrite each other.
 */
@Entity
@Table(name = "incidents")
public class Incident {

    public static final String KEY_PREFIX = "INCIDENT-";
    static final int MAX_TITLE = 200;

    @Id
    private UUID id;

    @Column(name = "organization_id", nullable = false, updatable = false)
    private UUID organizationId;

    @Column(name = "project_id", nullable = false, updatable = false)
    private UUID projectId;

    @Column(name = "environment_id", updatable = false)
    private UUID environmentId;

    @Column(name = "number", nullable = false, updatable = false)
    private long number;

    @Column(name = "title", nullable = false, updatable = false, length = MAX_TITLE)
    private String title;

    @Enumerated(EnumType.STRING)
    @Column(name = "severity", nullable = false, updatable = false, length = 4)
    private IncidentSeverity severity;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private IncidentStatus status;

    @Enumerated(EnumType.STRING)
    @Column(name = "source", nullable = false, updatable = false, length = 20)
    private IncidentSource source;

    @Column(name = "alert_rule_id", updatable = false)
    private UUID alertRuleId;

    @Column(name = "automation_id", updatable = false)
    private UUID automationId;

    @Column(name = "alert_fingerprint", updatable = false, length = 64)
    private String alertFingerprint;

    @Column(name = "opened_by", updatable = false)
    private UUID openedBy;

    @Column(name = "opened_at", nullable = false, updatable = false)
    private Instant openedAt;

    @Column(name = "acknowledged_at")
    private Instant acknowledgedAt;

    @Column(name = "mitigated_at")
    private Instant mitigatedAt;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    private long version;

    protected Incident() {
        // required by JPA
    }

    private Incident(UUID organizationId, UUID projectId, UUID environmentId, long number, String title,
                     IncidentSeverity severity, IncidentSource source, UUID alertRuleId, UUID openedBy, Instant now) {
        this.id = UUID.randomUUID();
        this.organizationId = organizationId;
        this.projectId = projectId;
        this.environmentId = environmentId;
        this.number = number;
        this.title = title;
        this.severity = severity;
        this.status = IncidentStatus.OPEN;
        this.source = source;
        this.alertRuleId = alertRuleId;
        this.openedBy = openedBy;
        this.openedAt = now;
        this.updatedAt = now;
    }

    /** Opened by a person. */
    public static Incident manual(UUID organizationId, UUID projectId, UUID environmentId, long number, String title,
                                  IncidentSeverity severity, UUID openedBy, Instant now) {
        if (openedBy == null) {
            throw new IllegalArgumentException("a manual incident has an author");
        }
        return new Incident(organizationId, projectId, environmentId, number, validTitle(title),
                severity == null ? IncidentSeverity.SEV3 : severity, IncidentSource.MANUAL, null, openedBy, now);
    }

    /** Opened by an automation (ADR-042): no author, the automation is the reason. */
    public static Incident fromAutomation(UUID organizationId, UUID projectId, UUID environmentId, long number,
                                          String title, IncidentSeverity severity, UUID automationId, Instant now) {
        if (automationId == null || severity == null) {
            throw new IllegalArgumentException("an automation incident names its automation and severity");
        }
        Incident incident = new Incident(organizationId, projectId, environmentId, number, validTitle(title), severity,
                IncidentSource.AUTOMATION, null, null, now);
        incident.automationId = automationId;
        return incident;
    }

    /** Opened by a Prometheus alert through Alertmanager (ADR-047): no author; the fingerprint dedupes. */
    public static Incident fromAlert(UUID organizationId, UUID projectId, long number, String title,
                                     IncidentSeverity severity, String fingerprint, Instant now) {
        if (fingerprint == null || severity == null) {
            throw new IllegalArgumentException("an alert incident has a fingerprint and a severity");
        }
        Incident incident = new Incident(organizationId, projectId, null, number, validTitle(title), severity,
                IncidentSource.ALERTMANAGER, null, null, now);
        incident.alertFingerprint = fingerprint;
        return incident;
    }

    /** Opened by an alert rule: no author, the rule is the reason. */
    public static Incident fromRule(AlertRule rule, UUID environmentId, long number, String title, Instant now) {
        return new Incident(rule.organizationId(), rule.projectId(), environmentId, number, validTitle(title),
                rule.severity(), IncidentSource.METRIC_RULE, rule.id(), null, now);
    }

    static String validTitle(String raw) {
        String trimmed = raw == null ? "" : raw.trim();
        if (trimmed.isEmpty() || trimmed.length() > MAX_TITLE) {
            throw new DomainValidationException("Incident title must be 1-" + MAX_TITLE + " characters.");
        }
        return trimmed;
    }

    public String key() {
        return KEY_PREFIX + number;
    }

    public UUID id() {
        return id;
    }

    public UUID organizationId() {
        return organizationId;
    }

    public UUID projectId() {
        return projectId;
    }

    public UUID environmentId() {
        return environmentId;
    }

    public long number() {
        return number;
    }

    public String title() {
        return title;
    }

    public IncidentSeverity severity() {
        return severity;
    }

    public IncidentStatus status() {
        return status;
    }

    public IncidentSource source() {
        return source;
    }

    public UUID alertRuleId() {
        return alertRuleId;
    }

    public UUID automationId() {
        return automationId;
    }

    public String alertFingerprint() {
        return alertFingerprint;
    }

    public UUID openedBy() {
        return openedBy;
    }

    public Instant openedAt() {
        return openedAt;
    }

    public Instant acknowledgedAt() {
        return acknowledgedAt;
    }

    public Instant mitigatedAt() {
        return mitigatedAt;
    }

    public Instant resolvedAt() {
        return resolvedAt;
    }

    public long version() {
        return version;
    }
}
