package com.nexus.api.identity.domain.model;

import com.nexus.api.identity.domain.valueobject.Email;
import com.nexus.api.shared.domain.DomainValidationException;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;

/**
 * User aggregate root. Maps to the {@code users} table defined in
 * {@code V1__init.sql}.
 *
 * <p>Per ADR-001, this class carries the minimum JPA annotations required
 * to be persisted directly - there is no separate duplicate "UserJpaEntity"
 * in the infrastructure layer. What infrastructure.persistence owns is the
 * Spring Data repository interface and the {@code Email} attribute
 * converter, not a second copy of this shape.
 *
 * <p>Password hashing and JWT issuance are deliberately kept out of this
 * class - a domain entity shouldn't know which hashing algorithm or token
 * library the application chose. See
 * {@code identity.application.service.PasswordHasher} and
 * {@code identity.application.service.TokenIssuer}.
 */
@Entity
@Table(name = "users")
public class User {

    @Id
    private UUID id;

    @Column(name = "email", nullable = false, unique = true)
    private Email email;

    @Column(name = "password_hash", nullable = false)
    private String passwordHash;

    @Column(name = "display_name", nullable = false)
    private String displayName;

    @Column(name = "is_active", nullable = false)
    private boolean active;

    @Column(name = "email_verified_at")
    private Instant emailVerifiedAt;

    @Column(name = "password_changed_at")
    private Instant passwordChangedAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    protected User() {
        // required by JPA
    }

    private User(UUID id, Email email, String passwordHash, String displayName, Instant now) {
        this.id = id;
        this.email = email;
        this.passwordHash = passwordHash;
        this.displayName = displayName;
        this.active = true;
        this.createdAt = now;
        this.updatedAt = now;
    }

    /**
     * Registers a new user. The caller is responsible for having already
     * hashed the password (see {@code PasswordHasher}) - this factory never
     * sees a raw password.
     */
    public static User register(Email email, String passwordHash, String displayName) {
        if (passwordHash == null || passwordHash.isBlank()) {
            throw new IllegalArgumentException("passwordHash must not be blank");
        }
        if (displayName == null || displayName.isBlank()) {
            throw new DomainValidationException("Display name must not be blank.");
        }
        return new User(UUID.randomUUID(), email, passwordHash, displayName, Instant.now());
    }

    /**
     * A user created on first sign-in through an external OIDC provider
     * (ADR-021). The provider vouched for the address, so it starts verified.
     * {@code unusableHash} hashes a secret nobody knows: password login is
     * impossible (and still costs one BCrypt comparison) until the person sets
     * a password through the reset flow.
     */
    public static User provisionExternal(Email email, String unusableHash, String displayName) {
        User user = register(email, unusableHash, displayName);
        user.emailVerifiedAt = user.createdAt;
        return user;
    }

    public UUID id() {
        return id;
    }

    public Email email() {
        return email;
    }

    public String passwordHash() {
        return passwordHash;
    }

    public String displayName() {
        return displayName;
    }

    public boolean isActive() {
        return active;
    }

    public boolean isEmailVerified() {
        return emailVerifiedAt != null;
    }

    public Instant passwordChangedAt() {
        return passwordChangedAt;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public long version() {
        return version;
    }
}
