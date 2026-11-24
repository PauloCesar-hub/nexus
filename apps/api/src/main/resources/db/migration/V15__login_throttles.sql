-- ROADMAP 3.4 / ADR-023: per-account login throttling. Keyed by the
-- NORMALIZED e-mail as typed - whether or not an account exists - so the
-- throttle can never tell an attacker which addresses are registered.
CREATE TABLE login_throttles (
    email_key         VARCHAR(320) PRIMARY KEY,
    attempts          INTEGER NOT NULL CHECK (attempts > 0),
    window_started_at TIMESTAMPTZ NOT NULL
);

-- For the cleanup job (Phase 7): delete windows that ended long ago.
CREATE INDEX idx_login_throttles_window ON login_throttles (window_started_at);
