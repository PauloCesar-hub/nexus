package com.nexus.api.organization.domain.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * Links a {@code User} (identity.domain.model.User - referenced here only
 * by UUID, never by JPA relation, to keep the two bounded contexts
 * decoupled per ADR-001) to an {@code Organization}, with a {@code Role}.
 *
 * <p>This is the record {@code OrganizationAccessService} checks to answer
 * "is this caller allowed to see this organization at all" - the tenant
 * escape defense described in project brief section 10.
 */
@Entity
@Table(name = "organization_members")
public class OrganizationMember {

    @Id
    private UUID id;

    @Column(name = "organization_id", nullable = false)
    private UUID organizationId;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "role_id", nullable = false)
    private UUID roleId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected OrganizationMember() {
        // required by JPA
    }

    private OrganizationMember(UUID id, UUID organizationId, UUID userId, UUID roleId, Instant now) {
        this.id = id;
        this.organizationId = organizationId;
        this.userId = userId;
        this.roleId = roleId;
        this.createdAt = now;
    }

    public static OrganizationMember join(UUID organizationId, UUID userId, UUID roleId) {
        return new OrganizationMember(UUID.randomUUID(), organizationId, userId, roleId, Instant.now());
    }

    public UUID id() {
        return id;
    }

    public UUID organizationId() {
        return organizationId;
    }

    public UUID userId() {
        return userId;
    }

    public UUID roleId() {
        return roleId;
    }

    public Instant createdAt() {
        return createdAt;
    }

    /**
     * Load-modify-save is safe HERE (unlike Issue, ADR-002) because every
     * membership change holds the organization row lock (ADR-013).
     */
    public void changeRole(UUID newRoleId) {
        this.roleId = newRoleId;
    }
}
