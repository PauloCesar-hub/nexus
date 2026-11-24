-- ROADMAP 2.6 / ADR-017: nothing a normal API call does is irreversible.
--   projects: archived (read-only, hidden from default listings, restorable)
--   issues:   managers move them to a trash (invisible, restorable)
ALTER TABLE projects ADD COLUMN archived_at TIMESTAMPTZ;
ALTER TABLE issues ADD COLUMN deleted_at TIMESTAMPTZ;
ALTER TABLE issues ADD COLUMN deleted_by UUID REFERENCES users (id) ON DELETE SET NULL;
