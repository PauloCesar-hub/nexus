-- ROADMAP 4 / ADR-024: the audit trail over audit_events (created in V1).

-- 4.4: platform-level events (USER_REGISTERED: a user exists before any
-- organization) have NO tenant. They are never visible through an
-- organization's audit API.
ALTER TABLE audit_events ALTER COLUMN tenant_id DROP NOT NULL;
ALTER TABLE audit_events ADD CONSTRAINT chk_audit_events_type CHECK (type ~ '^[A-Z][A-Z_]{2,99}$');

-- 4.3: the listing is "this tenant, newest first, keyset on (occurred_at, id)".
DROP INDEX idx_audit_events_tenant;
DROP INDEX idx_audit_events_occurred_at;
CREATE INDEX idx_audit_events_tenant_occurred ON audit_events (tenant_id, occurred_at, id);

-- 4.2: append-only, enforced by the database. REVOKE would not do it: the
-- application's role OWNS the table, and owners bypass grants. A trigger
-- stops every UPDATE, DELETE and TRUNCATE, whoever issues it.
CREATE FUNCTION audit_events_append_only() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    -- Default SQLSTATE P0001 on purpose: a class-42 code (e.g. insufficient_privilege)
    -- is reported by Spring as "bad SQL grammar", which misleads whoever reads the log.
    RAISE EXCEPTION 'audit_events is append-only (ADR-024): % refused', TG_OP;
END;
$$;

CREATE TRIGGER trg_audit_events_no_update_delete
    BEFORE UPDATE OR DELETE ON audit_events
    FOR EACH ROW EXECUTE FUNCTION audit_events_append_only();

CREATE TRIGGER trg_audit_events_no_truncate
    BEFORE TRUNCATE ON audit_events
    FOR EACH STATEMENT EXECUTE FUNCTION audit_events_append_only();

-- Who may read an organization's audit trail: OWNER and ADMIN.
INSERT INTO permissions (code, description) VALUES
    ('audit.read', 'Read the audit trail of the organization');

INSERT INTO role_permissions (role_id, permission_id)
SELECT r.id, p.id FROM roles r JOIN permissions p ON p.code = 'audit.read'
WHERE r.name IN ('OWNER', 'ADMIN');
