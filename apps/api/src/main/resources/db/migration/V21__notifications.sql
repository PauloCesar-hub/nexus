-- ROADMAP 5.4 / ADR-029: in-app notifications. Ids and enums only (no titles
-- or bodies - clients fetch the issue, which also keeps the text current).
CREATE TABLE notifications (
    id           UUID PRIMARY KEY,
    recipient_id UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    tenant_id    UUID NOT NULL,                  -- organization the issue belongs to
    type         VARCHAR(40) NOT NULL CHECK (type IN ('ISSUE_CREATED', 'ISSUE_ASSIGNED', 'ISSUE_STATUS_CHANGED')),
    issue_id     UUID NOT NULL,
    project_id   UUID NOT NULL,
    actor_id     UUID,
    event_id     UUID NOT NULL,                  -- the integration event that caused it
    data         JSONB NOT NULL DEFAULT '{}'::jsonb,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    read_at      TIMESTAMPTZ,
    -- Safety net under processed_events (ADR-028): one notification per event per person.
    CONSTRAINT uq_notifications_event_recipient UNIQUE (event_id, recipient_id)
);

-- "My notifications, newest first" (keyset), and the unread badge.
CREATE INDEX idx_notifications_recipient_created ON notifications (recipient_id, created_at, id);
CREATE INDEX idx_notifications_recipient_unread ON notifications (recipient_id) WHERE read_at IS NULL;
-- Cleanup when someone leaves an organization.
CREATE INDEX idx_notifications_recipient_tenant ON notifications (recipient_id, tenant_id);
