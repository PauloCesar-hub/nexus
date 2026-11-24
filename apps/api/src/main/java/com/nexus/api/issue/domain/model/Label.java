package com.nexus.api.issue.domain.model;

import com.nexus.api.shared.domain.DomainValidationException;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * A project-scoped issue label (ROADMAP 2.5, ADR-016). Names are unique per
 * project case-insensitively (V8: unique index on lower(name)); colours are
 * {@code #RRGGBB}, normalised to upper case. Edited only by project managers;
 * a rename racing another rename is last-writer-wins (no invariant at stake).
 */
@Entity
@Table(name = "issue_labels")
public class Label {

    private static final Pattern COLOR = Pattern.compile("^#[0-9A-F]{6}$");
    private static final int MAX_NAME = 100;

    @Id
    private UUID id;

    @Column(name = "project_id", nullable = false)
    private UUID projectId;

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    @Column(name = "color", nullable = false, length = 7)
    private String color;

    @Version
    private Long version;

    protected Label() {
        // required by JPA
    }

    private Label(UUID id, UUID projectId, String name, String color) {
        this.id = id;
        this.projectId = projectId;
        this.name = name;
        this.color = color;
    }

    public static Label create(UUID projectId, String name, String color) {
        return new Label(UUID.randomUUID(), projectId, validName(name),
                color == null ? "#999999" : validColor(color));
    }

    /** Null arguments keep the current value. */
    public void update(String newName, String newColor) {
        if (newName != null) {
            this.name = validName(newName);
        }
        if (newColor != null) {
            this.color = validColor(newColor);
        }
    }

    private static String validName(String raw) {
        String trimmed = raw == null ? "" : raw.trim();
        if (trimmed.isEmpty() || trimmed.length() > MAX_NAME) {
            throw new DomainValidationException("Label name must be 1-" + MAX_NAME + " characters.");
        }
        return trimmed;
    }

    private static String validColor(String raw) {
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        if (!COLOR.matcher(normalized).matches()) {
            throw new DomainValidationException("Color must be #RRGGBB, e.g. #D73A4A.");
        }
        return normalized;
    }

    public UUID id() {
        return id;
    }

    public UUID projectId() {
        return projectId;
    }

    public String name() {
        return name;
    }

    public String color() {
        return color;
    }
}
