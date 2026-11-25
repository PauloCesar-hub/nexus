package com.nexus.api.deployment.domain.model;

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
import java.util.regex.Pattern;

/**
 * One release of a project to one of its environments (ROADMAP 8.2, ADR-039).
 * Created QUEUED; after that it changes ONLY through the repository's
 * status-conditioned UPDATE ({@code transition}), driven by
 * {@link DeploymentTransitions} - never {@code setX(); save()}: two workers
 * (or a worker and a cancel) racing on the same row must not both win.
 */
@Entity
@Table(name = "deployments")
public class Deployment {

    /** Semver-friendly: {@code 1.4.2}, {@code 2026.11.25-rc1}, {@code a1b2c3d}, {@code 1.0.0+build.7}. */
    private static final Pattern RELEASE = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._+-]{0,99}$");

    @Id
    private UUID id;

    @Column(name = "organization_id", nullable = false, updatable = false)
    private UUID organizationId;

    @Column(name = "project_id", nullable = false, updatable = false)
    private UUID projectId;

    @Column(name = "environment_id", nullable = false, updatable = false)
    private UUID environmentId;

    @Column(name = "release", nullable = false, updatable = false, length = 100)
    private String release;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private DeploymentStatus status;

    @Enumerated(EnumType.STRING)
    @Column(name = "failed_step", length = 20)
    private DeploymentStep failedStep;

    @Column(name = "rollback_target_id")
    private UUID rollbackTargetId;

    @Column(name = "requested_by", nullable = false, updatable = false)
    private UUID requestedBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "started_at")
    private Instant startedAt;

    @Column(name = "finished_at")
    private Instant finishedAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    private long version;

    protected Deployment() {
        // required by JPA
    }

    private Deployment(UUID organizationId, UUID projectId, UUID environmentId, String release, UUID requestedBy,
                       Instant now) {
        this.id = UUID.randomUUID();
        this.organizationId = organizationId;
        this.projectId = projectId;
        this.environmentId = environmentId;
        this.release = release;
        this.status = DeploymentStatus.QUEUED;
        this.requestedBy = requestedBy;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public static Deployment request(UUID organizationId, UUID projectId, UUID environmentId, String release,
                                     UUID requestedBy, Instant now) {
        if (organizationId == null || projectId == null || environmentId == null || requestedBy == null) {
            throw new IllegalArgumentException("organization, project, environment and requester are required");
        }
        return new Deployment(organizationId, projectId, environmentId, validRelease(release), requestedBy, now);
    }

    static String validRelease(String raw) {
        String trimmed = raw == null ? "" : raw.trim();
        if (!RELEASE.matcher(trimmed).matches()) {
            throw new DomainValidationException("Release must be 1-100 characters: letters, digits, '.', '_', '+'"
                    + " and '-', starting with a letter or digit (e.g. 1.4.2 or a commit hash).");
        }
        return trimmed;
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

    public String release() {
        return release;
    }

    public DeploymentStatus status() {
        return status;
    }

    public DeploymentStep failedStep() {
        return failedStep;
    }

    public UUID rollbackTargetId() {
        return rollbackTargetId;
    }

    public UUID requestedBy() {
        return requestedBy;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant startedAt() {
        return startedAt;
    }

    public Instant finishedAt() {
        return finishedAt;
    }

    public long version() {
        return version;
    }
}
