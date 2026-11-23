package com.nexus.api.organization.domain.model;

import com.nexus.api.organization.domain.valueobject.Slug;
import com.nexus.api.shared.domain.DomainValidationException;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;

/**
 * Organization aggregate root - the tenant boundary (project brief,
 * section 10). Maps directly to the {@code organizations} table; see
 * {@code User} for why there's no separate JPA entity in infrastructure.
 */
@Entity
@Table(name = "organizations")
public class Organization {

    @Id
    private UUID id;

    @Column(name = "name", nullable = false)
    private String name;

    @Column(name = "slug", nullable = false, unique = true)
    private Slug slug;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    protected Organization() {
        // required by JPA
    }

    private Organization(UUID id, String name, Slug slug, Instant now) {
        this.id = id;
        this.name = name;
        this.slug = slug;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public static Organization create(String name, Slug slug) {
        if (name == null || name.isBlank()) {
            throw new DomainValidationException("Name must not be blank.");
        }
        return new Organization(UUID.randomUUID(), name, slug, Instant.now());
    }

    public UUID id() {
        return id;
    }

    public String name() {
        return name;
    }

    public Slug slug() {
        return slug;
    }

    public Instant createdAt() {
        return createdAt;
    }
}
