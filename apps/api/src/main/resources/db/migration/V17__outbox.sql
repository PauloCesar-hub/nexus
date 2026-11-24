-- ROADMAP 5.1 / ADR-025: transactional outbox. Written in the SAME transaction
-- as the business change (BEFORE_COMMIT), so an event exists if and only if
-- the change committed. A relay delivers each row at least once.
CREATE TABLE outbox_events (
    id             UUID PRIMARY KEY,                -- the eventId consumers deduplicate on (5.3)
    event_type     VARCHAR(100) NOT NULL,           -- logical name (simple class name), never a package path
    payload        JSONB NOT NULL,
    tenant_id      UUID,                            -- request context replayed for consumers (ADR-022)
    actor_id       UUID,
    occurred_at    TIMESTAMPTZ NOT NULL,
    created_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    available_at   TIMESTAMPTZ NOT NULL DEFAULT now(),  -- retry backoff: not before this
    attempts       INTEGER NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    last_error     VARCHAR(200),                    -- exception class only, never a message (may hold data)
    published_at   TIMESTAMPTZ,
    dead_at        TIMESTAMPTZ,                     -- gave up: needs a human (the outbox's dead-letter state)
    CONSTRAINT chk_outbox_terminal CHECK (published_at IS NULL OR dead_at IS NULL)
);

-- The relay's claim query: pending, due, oldest first. Partial: published rows never match.
CREATE INDEX idx_outbox_pending ON outbox_events (available_at, created_at, id)
    WHERE published_at IS NULL AND dead_at IS NULL;
-- Retention cleanup of delivered rows.
CREATE INDEX idx_outbox_published ON outbox_events (published_at) WHERE published_at IS NOT NULL;
