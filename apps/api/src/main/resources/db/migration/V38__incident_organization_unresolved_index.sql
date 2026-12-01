-- ADR-075: the same list with unresolved incidents only, which are few among many resolved ones.
CREATE INDEX CONCURRENTLY idx_incidents_org_unresolved_opened ON incidents (organization_id, opened_at, id)
    WHERE status <> 'RESOLVED';
