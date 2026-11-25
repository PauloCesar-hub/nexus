-- ROADMAP 9.4 / ADR-047: incidents opened by Prometheus alerts through Alertmanager.
-- alert_fingerprint = Alertmanager's fingerprint (hex) of the alert's label set:
-- at most ONE unresolved incident per alert, however often Alertmanager re-sends it.
ALTER TABLE incidents ADD COLUMN alert_fingerprint VARCHAR(64);
ALTER TABLE incidents DROP CONSTRAINT chk_incidents_source;
ALTER TABLE incidents ADD CONSTRAINT chk_incidents_source
    CHECK (source IN ('MANUAL', 'METRIC_RULE', 'AUTOMATION', 'ALERTMANAGER'));
ALTER TABLE incidents ADD CONSTRAINT chk_incidents_source_alert
    CHECK ((source = 'ALERTMANAGER') = (alert_fingerprint IS NOT NULL));
CREATE UNIQUE INDEX uq_incidents_unresolved_alert ON incidents (organization_id, alert_fingerprint)
    WHERE status <> 'RESOLVED' AND alert_fingerprint IS NOT NULL;
