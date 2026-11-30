-- ROADMAP 14.4 (ADR-066 amendment): every instance counts dead events every 15 s
-- (nexus.outbox.dead). Without this index, each count reads the whole retention (7 days).
CREATE INDEX CONCURRENTLY idx_outbox_dead ON outbox_events (dead_at) WHERE dead_at IS NOT NULL;
