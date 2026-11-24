-- ROADMAP 5.3 / ADR-028: idempotency.

-- (1) Consumers under at-least-once delivery. A consumer records the event it
-- handled IN THE SAME TRANSACTION as its effects; a duplicate finds the row
-- and is skipped. Kept 30 days - longer than any redelivery window.
CREATE TABLE processed_events (
    consumer     VARCHAR(100) NOT NULL,
    event_id     UUID NOT NULL,
    processed_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (consumer, event_id)
);
CREATE INDEX idx_processed_events_processed_at ON processed_events (processed_at);

-- (2) Idempotency-Key on mutating HTTP requests. Scoped per user: one user's
-- key can never replay another user's response.
CREATE TABLE idempotency_keys (
    user_id         UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    idempotency_key VARCHAR(255) NOT NULL,
    request_hash    VARCHAR(64) NOT NULL,          -- SHA-256 of method + path + body
    state           VARCHAR(20) NOT NULL CHECK (state IN ('IN_PROGRESS', 'COMPLETED')),
    response_status INTEGER,
    response_type   VARCHAR(100),
    response_body   BYTEA,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at      TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (user_id, idempotency_key),
    CONSTRAINT chk_idempotency_completed CHECK (state <> 'COMPLETED' OR response_status IS NOT NULL)
);
CREATE INDEX idx_idempotency_keys_expires ON idempotency_keys (expires_at);
