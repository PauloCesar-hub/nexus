package com.nexus.api.project.domain.model;

import com.nexus.api.project.domain.valueobject.ProjectKey;
import com.nexus.api.shared.domain.DomainValidationException;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;

/**
 * Project aggregate root. Belongs to exactly one {@code Organization},
 * referenced by UUID only (never a JPA relation) - same cross-context
 * decoupling rule as everywhere else, per ADR-001.
 *
 * <p>This is the resource the pipeline in project brief section 10 uses as
 * its running example ({@code GET /projects/A1}) - see
 * {@code ProjectAccessService} for how the Tenant check actually happens
 * here.
 */
@Entity
@Table(name = "projects")
public class Project {

    @Id
    private UUID id;

    @Column(name = "organization_id", nullable = false)
    private UUID organizationId;

    @Column(name = "name", nullable = false)
    private String name;

    @Column(name = "key", nullable = false)
    private ProjectKey key;

    @Column(name = "description")
    private String description;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    protected Project() {
        // required by JPA
    }

    private Project(UUID id, UUID organizationId, String name, ProjectKey key, String description, Instant now) {
        this.id = id;
        this.organizationId = organizationId;
        this.name = name;
        this.key = key;
        this.description = description;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public static Project create(UUID organizationId, String name, ProjectKey key, String description) {
        if (organizationId == null) {
            throw new IllegalArgumentException("organizationId must not be null");
        }
        if (name == null || name.isBlank()) {
            throw new DomainValidationException("Name must not be blank.");
        }
        return new Project(UUID.randomUUID(), organizationId, name, key, description, Instant.now());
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

    public ProjectKey key() {
        return key;
    }

    public String description() {
        return description;
    }

    public Instant createdAt() {
        return createdAt;
    }
}
