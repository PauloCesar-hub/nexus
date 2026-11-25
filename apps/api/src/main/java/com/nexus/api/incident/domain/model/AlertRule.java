package com.nexus.api.incident.domain.model;

import com.nexus.api.shared.domain.DomainValidationException;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * "Open a {@code severity} incident when {@code metric comparator threshold}"
 * (ROADMAP 8.3, ADR-040), e.g. {@code error_rate GT 5}. Per project; with an
 * environment it only matches samples from that environment. Never deleted:
 * incidents reference it - disabled instead.
 */
@Entity
@Table(name = "alert_rules")
public class AlertRule {

    private static final Pattern METRIC = Pattern.compile("^[a-z][a-z0-9_.]{0,63}$");
    /** NUMERIC(20, 6): 14 integer digits, 6 decimals. */
    private static final BigDecimal MAX_ABS = new BigDecimal("99999999999999.999999");

    @Id
    private UUID id;

    @Column(name = "organization_id", nullable = false, updatable = false)
    private UUID organizationId;

    @Column(name = "project_id", nullable = false, updatable = false)
    private UUID projectId;

    @Column(name = "environment_id", updatable = false)
    private UUID environmentId;

    @Column(name = "metric", nullable = false, updatable = false, length = 64)
    private String metric;

    @Enumerated(EnumType.STRING)
    @Column(name = "comparator", nullable = false, updatable = false, length = 3)
    private AlertComparator comparator;

    @Column(name = "threshold", nullable = false, updatable = false, precision = 20, scale = 6)
    private BigDecimal threshold;

    @Enumerated(EnumType.STRING)
    @Column(name = "severity", nullable = false, updatable = false, length = 4)
    private IncidentSeverity severity;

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

    protected AlertRule() {
        // required by JPA
    }

    private AlertRule(UUID organizationId, UUID projectId, UUID environmentId, String metric,
                      AlertComparator comparator, BigDecimal threshold, IncidentSeverity severity, UUID createdBy,
                      Instant now) {
        this.id = UUID.randomUUID();
        this.organizationId = organizationId;
        this.projectId = projectId;
        this.environmentId = environmentId;
        this.metric = metric;
        this.comparator = comparator;
        this.threshold = threshold;
        this.severity = severity;
        this.enabled = true;
        this.createdBy = createdBy;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public static AlertRule create(UUID organizationId, UUID projectId, UUID environmentId, String metric,
                                   AlertComparator comparator, BigDecimal threshold, IncidentSeverity severity,
                                   UUID createdBy, Instant now) {
        if (comparator == null || severity == null) {
            throw new DomainValidationException("Comparator (GT, GTE, LT, LTE) and severity (SEV1-SEV4) are required.");
        }
        return new AlertRule(organizationId, projectId, environmentId, validMetric(metric), comparator,
                validValue(threshold), severity, createdBy, now);
    }

    /** Lower-cased with {@code Locale.ROOT}; dots and underscores allowed ({@code http.error_rate}). */
    public static String validMetric(String raw) {
        String normalized = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        if (!METRIC.matcher(normalized).matches()) {
            throw new DomainValidationException("Metric must be 1-64 characters: lower-case letters, digits, '_' "
                    + "and '.', starting with a letter.");
        }
        return normalized;
    }

    /** Fits the column: at most 6 decimals (rounded half-up), at most 14 integer digits. */
    public static BigDecimal validValue(BigDecimal raw) {
        if (raw == null) {
            throw new DomainValidationException("A numeric value is required.");
        }
        BigDecimal scaled = raw.setScale(6, java.math.RoundingMode.HALF_UP);
        if (scaled.abs().compareTo(MAX_ABS) > 0) {
            throw new DomainValidationException("Value out of range (at most 14 integer digits).");
        }
        return scaled;
    }

    /** Does this sample breach the rule? Environment-scoped rules ignore other environments' samples. */
    public boolean breachedBy(UUID sampleEnvironmentId, BigDecimal value) {
        boolean environmentMatches = environmentId == null || environmentId.equals(sampleEnvironmentId);
        return enabled && environmentMatches && comparator.breaches(value, threshold);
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

    public String metric() {
        return metric;
    }

    public AlertComparator comparator() {
        return comparator;
    }

    public BigDecimal threshold() {
        return threshold;
    }

    public IncidentSeverity severity() {
        return severity;
    }

    public boolean enabled() {
        return enabled;
    }

    public Instant createdAt() {
        return createdAt;
    }
}
