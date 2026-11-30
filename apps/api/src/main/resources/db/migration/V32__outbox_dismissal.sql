-- ADR-066 amendment: close a dead event that must not be replayed, without deleting it.
-- The reason is a closed list, never free text (it could hold tenant data). Who decided, and
-- why, goes on the incident.
ALTER TABLE outbox_events ADD COLUMN dismissed_at TIMESTAMPTZ;
ALTER TABLE outbox_events ADD COLUMN dismissal_reason VARCHAR(30);

-- Only a DEAD event can be dismissed. A replay clears dead_at, so it fails on a dismissed event.
-- NOT VALID here and VALIDATE in V33: in one transaction, the exclusive lock taken here would be
-- held while every row is checked.
ALTER TABLE outbox_events ADD CONSTRAINT chk_outbox_dismissal CHECK (
    (dismissed_at IS NULL AND dismissal_reason IS NULL)
    OR (dismissed_at IS NOT NULL AND dead_at IS NOT NULL AND dismissal_reason IS NOT NULL
        AND dismissal_reason IN ('HANDLED_MANUALLY', 'NO_LONGER_RELEVANT', 'UNSAFE_TO_REPLAY'))) NOT VALID;
