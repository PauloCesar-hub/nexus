-- ROADMAP 3.1 / ADR-020: opaque refresh tokens with rotation, revocation and
-- reuse detection. Only the SHA-256 of a token is stored (as in ADR-019).
CREATE TABLE refresh_tokens (
    id                UUID PRIMARY KEY,
    user_id           UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    -- One family per login. Rotation adds a member; reuse of a rotated member revokes them all.
    family_id         UUID NOT NULL,
    token_hash        VARCHAR(64) NOT NULL,
    expires_at        TIMESTAMPTZ NOT NULL,
    -- Absolute cap of the family: rotation never extends a session past it.
    family_expires_at TIMESTAMPTZ NOT NULL,
    created_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    rotated_at        TIMESTAMPTZ,
    revoked_at        TIMESTAMPTZ,
    CONSTRAINT uq_refresh_tokens_hash UNIQUE (token_hash),
    CONSTRAINT chk_refresh_tokens_hash CHECK (token_hash ~ '^[0-9a-f]{64}$'),
    CONSTRAINT chk_refresh_tokens_expiry CHECK (expires_at <= family_expires_at)
);

CREATE INDEX idx_refresh_tokens_family ON refresh_tokens (family_id);
-- "revoke every live session of this user" (password change/reset, deactivation).
CREATE INDEX idx_refresh_tokens_user_live ON refresh_tokens (user_id) WHERE revoked_at IS NULL;
