-- ROADMAP 2.8 / ADR-019: e-mail verification, password reset, deactivation.

ALTER TABLE users ADD COLUMN email_verified_at TIMESTAMPTZ;
ALTER TABLE users ADD COLUMN password_changed_at TIMESTAMPTZ;

-- Single-use, expiring account tokens. Only a SHA-256 HASH of the token is
-- stored: a database leak yields nothing usable. Consuming is
-- "UPDATE ... SET used_at = now() WHERE id = ? AND used_at IS NULL", so two
-- concurrent uses of one token cannot both succeed.
CREATE TABLE user_tokens (
    id          UUID PRIMARY KEY,
    user_id     UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    purpose     VARCHAR(30) NOT NULL,
    token_hash  VARCHAR(64) NOT NULL,
    expires_at  TIMESTAMPTZ NOT NULL,
    used_at     TIMESTAMPTZ,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_user_tokens_hash UNIQUE (token_hash),
    CONSTRAINT chk_user_tokens_hash CHECK (token_hash ~ '^[0-9a-f]{64}$'),
    CONSTRAINT chk_user_tokens_purpose CHECK (purpose IN ('EMAIL_VERIFICATION', 'PASSWORD_RESET'))
);

-- "invalidate this user's pending tokens of this purpose" when issuing a new one.
CREATE INDEX idx_user_tokens_user_purpose ON user_tokens (user_id, purpose) WHERE used_at IS NULL;
