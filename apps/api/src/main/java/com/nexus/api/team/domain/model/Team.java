package com.nexus.api.team.domain.model;

import com.nexus.api.shared.domain.DomainValidationException;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * A named group of organization members (ROADMAP 8.4, ADR-041): "Platform",
 * "Payments on-call". The slug is the stable identifier (unique per
 * organization, archived teams included); the name is free text. Never
 * hard-deleted: archived teams are read-only and keep their history.
 */
@Entity
@Table(name = "teams")
public class Team {

    static final int MAX_NAME = 100;
    static final int MAX_DESCRIPTION = 1000;
    private static final Pattern SLUG = Pattern.compile("^[a-z0-9][a-z0-9-]{0,39}$");

    @Id
    private UUID id;

    @Column(name = "organization_id", nullable = false, updatable = false)
    private UUID organizationId;

    @Column(name = "name", nullable = false, length = MAX_NAME)
    private String name;

    @Column(name = "slug", nullable = false, updatable = false, length = 40)
    private String slug;

    @Column(name = "description", length = MAX_DESCRIPTION)
    private String description;

    @Column(name = "archived_at")
    private Instant archivedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    private long version;

    protected Team() {
        // required by JPA
    }

    private Team(UUID organizationId, String name, String slug, String description, Instant now) {
        this.id = UUID.randomUUID();
        this.organizationId = organizationId;
        this.name = name;
        this.slug = slug;
        this.description = description;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public static Team create(UUID organizationId, String name, String slug, String description, Instant now) {
        if (organizationId == null) {
            throw new IllegalArgumentException("organizationId is required");
        }
        return new Team(organizationId, validName(name), validSlug(slug), validDescription(description), now);
    }

    /**
     * Null keeps the current value; an empty description clears it. The slug
     * never changes: it is what other systems and URLs hold on to.
     */
    public void update(String newName, String newDescription, Instant now) {
        requireActive();
        if (newName != null) {
            this.name = validName(newName);
        }
        if (newDescription != null) {
            this.description = validDescription(newDescription);
        }
        this.updatedAt = now;
    }

    /** @return false if it already was */
    public boolean archive(Instant now) {
        if (archivedAt != null) {
            return false;
        }
        archivedAt = now;
        updatedAt = now;
        return true;
    }

    /** @return false if it was not archived */
    public boolean restore(Instant now) {
        if (archivedAt == null) {
            return false;
        }
        archivedAt = null;
        updatedAt = now;
        return true;
    }

    public void requireActive() {
        if (archivedAt != null) {
            throw new TeamArchivedException();
        }
    }

    static String validName(String raw) {
        String trimmed = raw == null ? "" : raw.trim();
        if (trimmed.isEmpty() || trimmed.length() > MAX_NAME) {
            throw new DomainValidationException("Team name must be 1-" + MAX_NAME + " characters.");
        }
        return trimmed;
    }

    static String validSlug(String raw) {
        String normalized = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        if (!SLUG.matcher(normalized).matches()) {
            throw new DomainValidationException("Team slug must be 1-40 characters: lower-case letters, digits and "
                    + "dashes, starting with a letter or digit.");
        }
        return normalized;
    }

    /** Free text, stored verbatim (ADR-016); blank = none. */
    static String validDescription(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        if (raw.length() > MAX_DESCRIPTION) {
            throw new DomainValidationException("Team description must be at most " + MAX_DESCRIPTION + " characters.");
        }
        return raw;
    }

    public UUID id() {
        return id;
    }

    public UUID organizationId() {
        return organizationId;
    }

    public String name() {
        return name;
    }

    public String slug() {
        return slug;
    }

    public String description() {
        return description;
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
