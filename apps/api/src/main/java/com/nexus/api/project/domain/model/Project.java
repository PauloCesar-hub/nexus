package com.nexus.api.project.domain.model;

import com.nexus.api.project.domain.valueobject.ProjectKey;
import com.nexus.api.project.domain.valueobject.RepositoryUrl;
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

    @Enumerated(EnumType.STRING)
    @Column(name = "visibility", nullable = false, length = 20)
    private ProjectVisibility visibility;

    @Column(name = "repository_url", length = 300)
    private RepositoryUrl repositoryUrl;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "archived_at")
    private Instant archivedAt;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    protected Project() {
        // required by JPA
    }

    private Project(UUID id, UUID organizationId, String name, ProjectKey key, String description,
                    ProjectVisibility visibility, Instant now) {
        this.id = id;
        this.organizationId = organizationId;
        this.name = name;
        this.key = key;
        this.description = description;
        this.visibility = visibility;
        this.createdAt = now;
        this.updatedAt = now;
    }

    /** New projects are PRIVATE unless stated otherwise: secure by default (ADR-014). */
    public static Project create(UUID organizationId, String name, ProjectKey key, String description) {
        return create(organizationId, name, key, description, ProjectVisibility.PRIVATE);
    }

    public static Project create(UUID organizationId, String name, ProjectKey key, String description,
                                 ProjectVisibility visibility) {
        if (organizationId == null) {
            throw new IllegalArgumentException("organizationId must not be null");
        }
        if (name == null || name.isBlank()) {
            throw new DomainValidationException("Name must not be blank.");
        }
        return new Project(UUID.randomUUID(), organizationId, name, key, description,
                visibility == null ? ProjectVisibility.PRIVATE : visibility, Instant.now());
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

    public boolean isArchived() {
        return archivedAt != null;
    }

    public Instant archivedAt() {
        return archivedAt;
    }

    /** Read-only from now on (ADR-017). Idempotent. Concurrent changes -> @Version -> 409. */
    public void archive() {
        if (archivedAt == null) {
            this.archivedAt = Instant.now();
            this.updatedAt = this.archivedAt;
        }
    }

    public void restore() {
        if (archivedAt != null) {
            this.archivedAt = null;
            this.updatedAt = Instant.now();
        }
    }

    public ProjectVisibility visibility() {
        return visibility;
    }

    /**
     * Last writer wins: it's a single setting with no invariant across rows,
     * and only OWNER/ADMIN may change it (ADR-014).
     */
    public void changeVisibility(ProjectVisibility newVisibility) {
        this.visibility = newVisibility;
        this.updatedAt = Instant.now();
    }

    /** Null = no repository linked (ADR-074). */
    public RepositoryUrl repositoryUrl() {
        return repositoryUrl;
    }

    /** Null removes the link. */
    public void linkRepository(RepositoryUrl newUrl) {
        this.repositoryUrl = newUrl;
        this.updatedAt = Instant.now();
    }

    public String description() {
        return description;
    }

    public Instant createdAt() {
        return createdAt;
    }
}
