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
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * A deployment target of a project (ROADMAP 8.1, ADR-038): "production",
 * "staging-eu"... The name is an identifier (it will appear in deployment
 * commands and URLs): lower-case letters, digits and dashes, unique per
 * project - archived ones included, so history never becomes ambiguous.
 * Never hard-deleted: deployments (8.2) will reference it.
 */
@Entity
@Table(name = "environments")
public class Environment {

    static final int MAX_NAME = 40;
    private static final Pattern NAME = Pattern.compile("^[a-z0-9][a-z0-9-]{0," + (MAX_NAME - 1) + "}$");

    @Id
    private UUID id;

    @Column(name = "organization_id", nullable = false, updatable = false)
    private UUID organizationId;

    @Column(name = "project_id", nullable = false, updatable = false)
    private UUID projectId;

    @Column(name = "name", nullable = false, length = MAX_NAME)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(name = "tier", nullable = false, length = 20)
    private EnvironmentTier tier;

    @Column(name = "archived_at")
    private Instant archivedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    private long version;

    protected Environment() {
        // required by JPA
    }

    private Environment(UUID organizationId, UUID projectId, String name, EnvironmentTier tier, Instant now) {
        this.id = UUID.randomUUID();
        this.organizationId = organizationId;
        this.projectId = projectId;
        this.name = name;
        this.tier = tier;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public static Environment create(UUID organizationId, UUID projectId, String name, EnvironmentTier tier,
                                     Instant now) {
        if (organizationId == null || projectId == null) {
            throw new IllegalArgumentException("organizationId and projectId are required");
        }
        return new Environment(organizationId, projectId, validName(name), requireTier(tier), now);
    }

    /** Null arguments keep the current value. Archived environments are read-only. */
    public void update(String newName, EnvironmentTier newTier, Instant now) {
        requireActive();
        if (newName != null) {
            this.name = validName(newName);
        }
        if (newTier != null) {
            this.tier = newTier;
        }
        this.updatedAt = now;
    }

    /** @return false if it already was (idempotent: no event, no audit) */
    public boolean archive(Instant now) {
        if (archivedAt != null) {
            return false;
        }
        this.archivedAt = now;
        this.updatedAt = now;
        return true;
    }

    /** @return false if it was not archived */
    public boolean restore(Instant now) {
        if (archivedAt == null) {
            return false;
        }
        this.archivedAt = null;
        this.updatedAt = now;
        return true;
    }

    private void requireActive() {
        if (archivedAt != null) {
            throw new EnvironmentArchivedException();
        }
    }

    /** Trimmed and lower-cased with {@code Locale.ROOT}; the rules the database also enforces (V22). */
    static String validName(String raw) {
        String normalized = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        if (!NAME.matcher(normalized).matches()) {
            throw new DomainValidationException("Environment name must be 1-" + MAX_NAME
                    + " characters: lower-case letters, digits and dashes, starting with a letter or digit.");
        }
        return normalized;
    }

    private static EnvironmentTier requireTier(EnvironmentTier tier) {
        if (tier == null) {
            throw new DomainValidationException("Environment tier is required: DEVELOPMENT, STAGING or PRODUCTION.");
        }
        return tier;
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

    public EnvironmentTier tier() {
        return tier;
    }

    public boolean archived() {
        return archivedAt != null;
    }

    public Instant archivedAt() {
        return archivedAt;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant updatedAt() {
        return updatedAt;
    }

    public long version() {
        return version;
    }
}
