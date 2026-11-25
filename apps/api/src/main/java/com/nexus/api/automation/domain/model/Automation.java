package com.nexus.api.automation.domain.model;

import com.nexus.api.shared.domain.DomainValidationException;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * A project rule: trigger -> conditions -> action (ROADMAP 8.5, ADR-042).
 * Immutable once created except for enabled/disabled: a run must always refer
 * to the rule as it was when it fired - change = disable + create. Never deleted.
 *
 * <p>Conditions and parameters are TYPED, never an expression. Severities and
 * deployment statuses are stored and compared as enum NAMES: this context does
 * not depend on the incident or deployment domain (R6).
 */
@Entity
@Table(name = "automations")
public class Automation {

    static final int MAX_NAME = 100;
    static final int MAX_NOTE = 2000;
    /** Terminal deployment statuses (ADR-039), the only ones DEPLOYMENT_FINISHED sees. */
    public static final Set<String> FINISHED_STATUSES =
            Set.of("SUCCEEDED", "FAILED", "ROLLED_BACK", "ROLLBACK_FAILED", "CANCELLED");
    /** SEV1 = most severe (ADR-040). */
    static final Set<String> SEVERITIES = Set.of("SEV1", "SEV2", "SEV3", "SEV4");

    @Id
    private UUID id;

    @Column(name = "organization_id", nullable = false, updatable = false)
    private UUID organizationId;

    @Column(name = "project_id", nullable = false, updatable = false)
    private UUID projectId;

    @Column(name = "name", nullable = false, updatable = false, length = MAX_NAME)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(name = "trigger_type", nullable = false, updatable = false, length = 30)
    private AutomationTrigger trigger;

    @Column(name = "condition_statuses", updatable = false, length = 100)
    private String conditionStatuses;

    @Column(name = "condition_environment_id", updatable = false)
    private UUID conditionEnvironmentId;

    @Column(name = "condition_min_severity", updatable = false, length = 4)
    private String conditionMinSeverity;

    @Enumerated(EnumType.STRING)
    @Column(name = "action_type", nullable = false, updatable = false, length = 30)
    private AutomationAction action;

    @Column(name = "action_severity", updatable = false, length = 4)
    private String actionSeverity;

    @Column(name = "action_note", updatable = false)
    private String actionNote;

    @Column(name = "enabled", nullable = false)
    private boolean enabled;

    @Column(name = "created_by", nullable = false, updatable = false)
    private UUID createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    private long version;

    protected Automation() {
        // required by JPA
    }

    private Automation(UUID organizationId, UUID projectId, String name, AutomationTrigger trigger,
                       AutomationAction action, UUID createdBy, Instant now) {
        this.id = UUID.randomUUID();
        this.organizationId = organizationId;
        this.projectId = projectId;
        this.name = name;
        this.trigger = trigger;
        this.action = action;
        this.enabled = true;
        this.createdBy = createdBy;
        this.createdAt = now;
        this.updatedAt = now;
    }

    /** "When a deployment finishes with one of {@code statuses} (in {@code environmentId}), open a {@code severity} incident." */
    public static Automation onDeploymentFinished(UUID organizationId, UUID projectId, String name,
                                                  Set<String> statuses, UUID environmentId, String severity,
                                                  UUID createdBy, Instant now) {
        Automation a = new Automation(organizationId, projectId, validName(name), AutomationTrigger.DEPLOYMENT_FINISHED,
                AutomationAction.OPEN_INCIDENT, createdBy, now);
        a.conditionStatuses = validStatuses(statuses);
        a.conditionEnvironmentId = environmentId;
        a.actionSeverity = validSeverity(severity, "severity");
        return a;
    }

    /** "When an incident at least as severe as {@code minSeverity} opens, add {@code note} to it." */
    public static Automation onIncidentOpened(UUID organizationId, UUID projectId, String name, String minSeverity,
                                              String note, UUID createdBy, Instant now) {
        Automation a = new Automation(organizationId, projectId, validName(name), AutomationTrigger.INCIDENT_OPENED,
                AutomationAction.ADD_INCIDENT_NOTE, createdBy, now);
        a.conditionMinSeverity = minSeverity == null ? null : validSeverity(minSeverity, "minSeverity");
        a.actionNote = validNote(note);
        return a;
    }

    /** DEPLOYMENT_FINISHED: does this terminal status (in this environment) match? */
    public boolean matchesDeployment(String finishedStatus, UUID environmentId) {
        return enabled && trigger == AutomationTrigger.DEPLOYMENT_FINISHED
                && (conditionStatuses == null || statuses().contains(finishedStatus))
                && (conditionEnvironmentId == null || conditionEnvironmentId.equals(environmentId));
    }

    /** INCIDENT_OPENED: is the incident at least as severe as the condition? (SEV1 &lt; SEV2: lower = more severe) */
    public boolean matchesIncident(String severity) {
        return enabled && trigger == AutomationTrigger.INCIDENT_OPENED
                && (conditionMinSeverity == null || severity.compareTo(conditionMinSeverity) <= 0);
    }

    /** @return false if it already was */
    public boolean enable(Instant now) {
        if (enabled) {
            return false;
        }
        enabled = true;
        updatedAt = now;
        return true;
    }

    /** @return false if it already was */
    public boolean disable(Instant now) {
        if (!enabled) {
            return false;
        }
        enabled = false;
        updatedAt = now;
        return true;
    }

    static String validName(String raw) {
        String trimmed = raw == null ? "" : raw.trim();
        if (trimmed.isEmpty() || trimmed.length() > MAX_NAME) {
            throw new DomainValidationException("Automation name must be 1-" + MAX_NAME + " characters.");
        }
        return trimmed;
    }

    /** Null/empty = any terminal status. Stored sorted and comma-separated. */
    static String validStatuses(Set<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        TreeSet<String> normalized = raw.stream().map(s -> s == null ? "" : s.trim().toUpperCase(Locale.ROOT))
                .collect(Collectors.toCollection(TreeSet::new));
        if (!FINISHED_STATUSES.containsAll(normalized)) {
            throw new DomainValidationException("statuses must be among SUCCEEDED, FAILED, ROLLED_BACK, "
                    + "ROLLBACK_FAILED, CANCELLED.");
        }
        return String.join(",", normalized);
    }

    static String validSeverity(String raw, String field) {
        String normalized = raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
        if (!SEVERITIES.contains(normalized)) {
            throw new DomainValidationException(field + " must be one of SEV1, SEV2, SEV3, SEV4.");
        }
        return normalized;
    }

    /** Plain text, verbatim (ADR-016). */
    static String validNote(String raw) {
        if (raw == null || raw.isBlank() || raw.length() > MAX_NOTE) {
            throw new DomainValidationException("note must be 1-" + MAX_NOTE + " characters.");
        }
        return raw;
    }

    /** Empty = any terminal status. */
    public Set<String> statuses() {
        return conditionStatuses == null ? Set.of() : Set.of(conditionStatuses.split(","));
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

    public String name() {
        return name;
    }

    public AutomationTrigger trigger() {
        return trigger;
    }

    public UUID conditionEnvironmentId() {
        return conditionEnvironmentId;
    }

    public String conditionMinSeverity() {
        return conditionMinSeverity;
    }

    public AutomationAction action() {
        return action;
    }

    public String actionSeverity() {
        return actionSeverity;
    }

    public String actionNote() {
        return actionNote;
    }

    public boolean enabled() {
        return enabled;
    }

    public Instant createdAt() {
        return createdAt;
    }
}
