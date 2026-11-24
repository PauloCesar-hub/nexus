package com.nexus.api.identity.domain.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * Links an account at an external OIDC provider - {@code (issuer, subject)} -
 * to a local user (ADR-021). Immutable once created.
 */
@Entity
@Table(name = "external_identities")
public class ExternalIdentity {

    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "issuer", nullable = false)
    private String issuer;

    @Column(name = "subject", nullable = false)
    private String subject;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected ExternalIdentity() {
        // required by JPA
    }

    private ExternalIdentity(UUID userId, String issuer, String subject) {
        if (userId == null || issuer == null || issuer.isBlank() || subject == null || subject.isBlank()) {
            throw new IllegalArgumentException("userId, issuer and subject are required");
        }
        this.id = UUID.randomUUID();
        this.userId = userId;
        this.issuer = issuer;
        this.subject = subject;
        this.createdAt = Instant.now();
    }

    public static ExternalIdentity link(UUID userId, String issuer, String subject) {
        return new ExternalIdentity(userId, issuer, subject);
    }

    public UUID userId() {
        return userId;
    }
}
