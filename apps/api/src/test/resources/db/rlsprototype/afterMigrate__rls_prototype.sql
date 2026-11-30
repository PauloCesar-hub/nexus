-- PROTOTYPE (threat model R1), only with -Dnexus.test.rls=true. Never part of db/migration.
DROP POLICY IF EXISTS tenant ON alert_rules;
CREATE POLICY tenant ON alert_rules
    USING (organization_id = NULLIF(current_setting('nexus.tenant', true), '')::uuid);
ALTER TABLE alert_rules ENABLE ROW LEVEL SECURITY;
