package com.nexus.api.project.domain.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** A project grant tied to the organization membership that authorized it. */
@Entity
@Table(name = "project_members")
public class ProjectMember {

    @Id
    private UUID id;

    @Column(name = "project_id", nullable = false)
    private UUID projectId;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "organization_member_id", nullable = false)
    private UUID organizationMemberId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected ProjectMember() {
        // required by JPA
    }

    private ProjectMember(UUID id, UUID projectId, UUID userId, UUID organizationMemberId, Instant now) {
        this.id = id;
        this.projectId = projectId;
        this.userId = userId;
        this.organizationMemberId = organizationMemberId;
        this.createdAt = now;
    }

    public static ProjectMember join(UUID projectId, UUID userId, UUID organizationMemberId) {
        return new ProjectMember(UUID.randomUUID(), projectId, userId, organizationMemberId, Instant.now());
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
