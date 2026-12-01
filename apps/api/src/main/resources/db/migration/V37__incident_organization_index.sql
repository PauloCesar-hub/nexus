-- ADR-075: the organization's incident list, newest first (keyset on opened_at, id).
CREATE INDEX CONCURRENTLY idx_incidents_org_opened ON incidents (organization_id, opened_at, id);
