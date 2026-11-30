#!/usr/bin/env bash
# Row-level security lab (threat model R1): what PostgreSQL itself does, before any Java.
# Uses its own throwaway container and publishes no port. Needs docker.
#   tests/prototypes/rls/lab.sh
set -euo pipefail
C=nexus-rls-lab
IMAGE=pgvector/pgvector:0.8.1-pg16
trap 'docker rm -f $C >/dev/null 2>&1 || true' EXIT
docker rm -f $C >/dev/null 2>&1 || true
docker run -d --name $C -e POSTGRES_USER=nexus -e POSTGRES_PASSWORD=x -e POSTGRES_DB=nexus $IMAGE >/dev/null
for _ in $(seq 1 60); do docker exec $C psql -h 127.0.0.1 -U nexus -d nexus -tAc 'select 1' >/dev/null 2>&1 && break; sleep 1; done
q()   { docker exec -i $C psql -X -q -U "$1" -d nexus -tA -v ON_ERROR_STOP=0 2>&1; }
say() { printf '\n== %s\n' "$*"; }

q nexus <<'SQL'
CREATE EXTENSION btree_gin;
CREATE ROLE app_owner LOGIN NOSUPERUSER NOBYPASSRLS;
CREATE ROLE app_user  LOGIN NOSUPERUSER NOBYPASSRLS;
GRANT ALL ON SCHEMA public TO app_owner;
SET ROLE app_owner;
CREATE TABLE alert_rules (id uuid PRIMARY KEY, organization_id uuid NOT NULL, project_id uuid NOT NULL,
  metric text NOT NULL, enabled boolean NOT NULL DEFAULT true);
CREATE TABLE incidents (id uuid PRIMARY KEY, alert_rule_id uuid REFERENCES alert_rules (id));
-- org n = md5('org'||n), 20 projects each, 10 rules per project: 200,000 rules in 1,000 organizations
INSERT INTO alert_rules SELECT md5('rule'||g)::uuid, md5('org'||(g % 1000))::uuid, md5('prj'||(g % 20000))::uuid, 'm'||(g % 7)
  FROM generate_series(0, 199999) g;
CREATE INDEX idx_rules_project ON alert_rules (project_id, metric) WHERE enabled;
GRANT SELECT, INSERT, UPDATE, DELETE ON alert_rules, incidents TO app_user;
CREATE POLICY tenant ON alert_rules USING (organization_id = NULLIF(current_setting('nexus.tenant', true), '')::uuid);
ALTER TABLE alert_rules ENABLE ROW LEVEL SECURITY;
RESET ROLE;
ANALYZE;
SQL
VICTIM="md5('org1')::uuid"; MINE="md5('org2')"
COUNT='SELECT count(*) FROM alert_rules;'

say "1. Who does the policy apply to? (rows seen with NO tenant set; 200000 = no protection)"
echo "superuser, like compose and the tests:     $(echo "$COUNT" | q nexus)"
echo "table owner, ENABLE only:                  $(echo "$COUNT" | q app_owner)"
echo 'ALTER TABLE alert_rules FORCE ROW LEVEL SECURITY;' | q app_owner
echo "table owner, with FORCE:                   $(echo "$COUNT" | q app_owner)"
echo "superuser, with FORCE:                     $(echo "$COUNT" | q nexus)"
echo "separate role:                             $(echo "$COUNT" | q app_user)"
echo "owner turns it off by itself:              $(printf 'BEGIN; ALTER TABLE alert_rules DISABLE ROW LEVEL SECURITY; %s ROLLBACK;' "$COUNT" | q app_owner | tr '\n' ' ')"
echo "separate role tries the same:              $(echo 'ALTER TABLE alert_rules DISABLE ROW LEVEL SECURITY;' | q app_user)"

say "2. A query WITHOUT its tenant filter (tenant = org2, 200 rules; the target is org1)"
q app_user <<SQL
BEGIN; SELECT set_config('nexus.tenant', $MINE, true) \g /dev/null
SELECT 'all rows, no filter: ' || count(*) || ', of the victim: ' || count(*) FILTER (WHERE organization_id = $VICTIM) FROM alert_rules;
SELECT 'victim rule by id:   ' || count(*) FROM alert_rules WHERE id = md5('rule1')::uuid;
WITH u AS (UPDATE alert_rules SET enabled = false WHERE id = md5('rule1')::uuid RETURNING 1) SELECT 'victim rows updated: ' || count(*) FROM u;
WITH d AS (DELETE FROM alert_rules WHERE id = md5('rule1')::uuid RETURNING 1) SELECT 'victim rows deleted: ' || count(*) FROM d;
SAVEPOINT s;
INSERT INTO alert_rules VALUES (gen_random_uuid(), $VICTIM, gen_random_uuid(), 'm');
ROLLBACK TO s;
SELECT 'foreign key to the victim rule (no error = accepted):';
INSERT INTO incidents VALUES (gen_random_uuid(), md5('rule1')::uuid);
SELECT 'set the tenant to the victim ourselves: ' || count(*) FROM (SELECT set_config('nexus.tenant', md5('org1'), true)) s, alert_rules;
ROLLBACK;
SQL

say "3. Does the tenant stay on the connection? (one session, like a pooled connection)"
q app_user <<SQL
SELECT 'never set:                        ' || count(*) || ', setting is null: ' || (current_setting('nexus.tenant', true) IS NULL) FROM alert_rules;
BEGIN; SELECT set_config('nexus.tenant', $MINE, true) \g /dev/null
SELECT 'transaction-local, inside:        ' || count(*) FROM alert_rules; COMMIT;
SELECT 'transaction-local, after COMMIT:  ' || count(*) || ', setting is null: ' || (current_setting('nexus.tenant', true) IS NULL) || ', is empty: ' || (current_setting('nexus.tenant', true) = '') FROM alert_rules;
SELECT set_config('nexus.tenant', $MINE, false) \g /dev/null
SELECT 'SESSION setting, next "request":  ' || count(*) || '   <- a leak' FROM alert_rules;
SQL
echo "a policy without NULLIF, on a reused connection:"
q app_owner <<'SQL'
CREATE TABLE naive (organization_id uuid); GRANT SELECT ON naive TO app_user; INSERT INTO naive VALUES (gen_random_uuid());
CREATE POLICY tenant ON naive USING (organization_id = current_setting('nexus.tenant', true)::uuid);
ALTER TABLE naive ENABLE ROW LEVEL SECURITY;
SQL
q app_user <<SQL
BEGIN; SELECT set_config('nexus.tenant', $MINE, true) \g /dev/null
COMMIT;
SELECT count(*) FROM naive;
SQL

say "4. Plan and cost for the usual query (by project)"
PRJ="md5('prj2')::uuid"
echo "EXPLAIN (COSTS OFF) SELECT * FROM alert_rules WHERE project_id = $PRJ AND enabled;" | q app_user
bench() { docker exec -i $C sh -c 'cat > /tmp/b.sql' ; docker exec $C pgbench -n -U "$1" -d nexus -f /tmp/b.sql -c 4 -j 2 -T 8 -M prepared 2>&1 | grep -E 'tps|latency average' | tr '\n' ' '; echo; }
docker exec -i $C psql -X -q -U nexus -d nexus -c 'SELECT pg_stat_reset()' >/dev/null
for run in 1 2; do
  printf 'run %s  no RLS (superuser), BEGIN+SELECT+COMMIT:            ' $run
  bench nexus <<SQL
BEGIN;
SELECT * FROM alert_rules WHERE project_id = $PRJ AND enabled;
COMMIT;
SQL
  printf 'run %s  RLS, plus one set_config round trip:                ' $run
  bench app_user <<SQL
BEGIN;
SELECT set_config('nexus.tenant', $MINE, true);
SELECT * FROM alert_rules WHERE project_id = $PRJ AND enabled;
COMMIT;
SQL
  printf 'run %s  no RLS, with the same extra set_config round trip:  ' $run
  bench nexus <<SQL
BEGIN;
SELECT set_config('nexus.tenant', $MINE, true);
SELECT * FROM alert_rules WHERE project_id = $PRJ AND enabled;
COMMIT;
SQL
done

say "5. Full-text search (ADR-053) under RLS: 300,000 issues, 2,000 in the project, one organization per 10 projects"
q app_owner <<'SQL'
CREATE TABLE issues (id uuid PRIMARY KEY, organization_id uuid NOT NULL, project_id uuid NOT NULL, title text NOT NULL);
INSERT INTO issues SELECT md5('i'||g)::uuid, md5('org'||((g % 150) / 10))::uuid, md5('prj'||(g % 150))::uuid,
  'ticket '||md5(g::text)||CASE WHEN g % 15000 = 2 THEN ' checkout' ELSE '' END FROM generate_series(0, 299999) g;
CREATE INDEX idx_issue_text ON issues USING gin (project_id, to_tsvector('simple', title));
GRANT SELECT ON issues TO app_user;
CREATE POLICY tenant ON issues USING (organization_id = NULLIF(current_setting('nexus.tenant', true), '')::uuid);
ALTER TABLE issues ENABLE ROW LEVEL SECURITY;
SQL
echo 'VACUUM ANALYZE issues;' | q nexus
SEARCH="EXPLAIN (ANALYZE, COSTS OFF, TIMING OFF, SUMMARY ON) SELECT id FROM issues WHERE project_id = $PRJ AND to_tsvector('simple', title) @@ websearch_to_tsquery('simple', 'checkout')"
echo "-- is the @@ operator's function leakproof? $(echo "SELECT proleakproof FROM pg_proc WHERE oid = (SELECT oprcode FROM pg_operator WHERE oid = '@@(tsvector,tsquery)'::regoperator)" | q nexus)"
echo "-- without RLS:"; echo "$SEARCH" | q nexus
echo "-- with RLS:";    printf "BEGIN; SELECT set_config('nexus.tenant', md5('org0'), true) \\\\g /dev/null\n%s;\nROLLBACK;" "$SEARCH" | q app_user
