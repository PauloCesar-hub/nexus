package com.nexus.api.identity.domain.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/**
 * One member of a refresh-token family (ADR-020). Holds only the SHA-256 of
 * the secret. State changes (rotate, revoke) are conditional UPDATEs in the
 * repository, under the owning user row lock - never load-modify-save.
 */
@Entity
@Table(name = "refresh_tokens")
public class RefreshToken {

    /** Sliding lifetime of one token. */
    public static final Duration LIFETIME = Duration.ofDays(14);
    /** Absolute lifetime of a login session (family), however often it is refreshed. */
    public static final Duration FAMILY_LIFETIME = Duration.ofDays(30);
    /**
     * How long a JUST-rotated token may be exchanged again without counting as reuse (ADR-020,
     * amended 2026-11-26). Several web BFF replicas each refresh the same browser session when
     * its access token expires; their single-flight is per process (ADR-057), so the losers
     * present the token the winner just rotated. Equal to the BFF's share window.
     */
    public static final Duration REUSE_GRACE = Duration.ofSeconds(10);
    /** Successors one token may have in total (its normal one included): grace is not a mint. */
    public static final int MAX_SUCCESSORS = 8;

    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "family_id", nullable = false)
    private UUID familyId;

    @Column(name = "token_hash", nullable = false, length = 64)
    private String tokenHash;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "family_expires_at", nullable = false)
    private Instant familyExpiresAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "rotated_at")
    private Instant rotatedAt;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    protected RefreshToken() {
        // required by JPA
    }

    private RefreshToken(UUID userId, UUID familyId, String tokenHash, Instant familyExpiresAt, Instant now) {
        this.id = UUID.randomUUID();
        this.userId = userId;
        this.familyId = familyId;
        this.tokenHash = tokenHash;
        this.createdAt = now;
        this.familyExpiresAt = familyExpiresAt;
        Instant sliding = now.plus(LIFETIME);
        this.expiresAt = sliding.isBefore(familyExpiresAt) ? sliding : familyExpiresAt;
    }

    /** First token of a new login session. */
    public static RefreshToken startFamily(UUID userId, String tokenHash) {
        Instant now = Instant.now();
        return new RefreshToken(userId, UUID.randomUUID(), tokenHash, now.plus(FAMILY_LIFETIME), now);
    }

    /** The token that replaces this one: same family, same absolute cap. */
    public RefreshToken successor(String tokenHash) {
        return new RefreshToken(userId, familyId, tokenHash, familyExpiresAt, Instant.now());
    }

    public UUID id() {
        return id;
    }

    public UUID userId() {
        return userId;
    }

    public UUID familyId() {
        return familyId;
    }

    public Instant expiresAt() {
        return expiresAt;
    }

    public boolean isRotated() {
        return rotatedAt != null;
    }

    public Instant rotatedAt() {
        return rotatedAt;
    }

    /** Rotated less than {@link #REUSE_GRACE} ago (and not in the future: a clock gone back is no grace). */
    public boolean isWithinReuseGrace(Instant now) {
        return rotatedAt != null && !now.isBefore(rotatedAt) && now.isBefore(rotatedAt.plus(REUSE_GRACE));
    }

    public boolean isRevoked() {
        return revokedAt != null;
    }

    public boolean isFamilyExpired(Instant now) {
        return !now.isBefore(familyExpiresAt);
    }

    public boolean isExpired(Instant now) {
        return !now.isBefore(expiresAt);
    }
}
