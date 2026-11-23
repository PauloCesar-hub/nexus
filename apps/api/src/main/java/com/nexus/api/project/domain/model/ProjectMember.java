package com.nexus.api.project.domain.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * Links a user to a project. Populated today (the creator gets a row when
 * the project is created), but NOT YET enforced as an access gate - see
 * {@code ProjectAccessService}'s Javadoc. Today, read access to a project
 * is granted to any member of its organization, full stop. This table
 * exists so that when per-project membership enforcement lands, it's a
 * feature flip on read logic, not a backfill migration to reconstruct who
 * was "supposed" to be on which project.
 */
@Entity
@Table(name = "project_members")
public class ProjectMember {

    @Id
    private UUID id;

    @Column(name = "project_id", nullable = false)
    private UUID projectId;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected ProjectMember() {
        // required by JPA
    }

    private ProjectMember(UUID id, UUID projectId, UUID userId, Instant now) {
        this.id = id;
        this.projectId = projectId;
        this.userId = userId;
        this.createdAt = now;
    }

    public static ProjectMember join(UUID projectId, UUID userId) {
        return new ProjectMember(UUID.randomUUID(), projectId, userId, Instant.now());
    }

    public UUID id() {
        return id;
    }

    public UUID projectId() {
        return projectId;
    }

    public UUID userId() {
        return userId;
    }

    public Instant createdAt() {
        return createdAt;
    }
}
