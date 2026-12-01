package com.nexus.api.incident.infrastructure.persistence;

import com.nexus.api.incident.domain.model.Incident;
import com.nexus.api.incident.domain.model.IncidentStatus;
import com.nexus.api.incident.domain.model.TimelineEntry;
import com.nexus.api.incident.domain.model.TimelineKind;
import com.nexus.api.incident.domain.repository.IncidentRepository;
import com.nexus.api.shared.domain.pagination.Keyset;
import com.nexus.api.shared.infrastructure.persistence.KeysetJpql;
import jakarta.persistence.EntityManager;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class IncidentRepositoryAdapter implements IncidentRepository {

    private final IncidentJpaRepository jpa;
    private final EntityManager entityManager;
    private final JdbcTemplate jdbc;

    public IncidentRepositoryAdapter(IncidentJpaRepository jpa, EntityManager entityManager, JdbcTemplate jdbc) {
        this.jpa = jpa;
        this.entityManager = entityManager;
        this.jdbc = jdbc;
    }

    @Override
    public long nextNumber(UUID organizationId) {
        Long next = jdbc.queryForObject("""
                INSERT INTO incident_counters (organization_id, last_number) VALUES (?, 1)
                ON CONFLICT (organization_id) DO UPDATE SET last_number = incident_counters.last_number + 1
                RETURNING last_number""", Long.class, organizationId);
        return next;
    }

    @Override
    public Incident insert(Incident incident) {
        return jpa.saveAndFlush(incident);
    }

    /** Status changes are SQL updates: never answer from a possibly stale managed copy. */
    @Override
    public Optional<Incident> findById(UUID id) {
        Incident cached = entityManager.find(Incident.class, id);
        if (cached != null) {
            entityManager.detach(cached);
        }
        return jpa.findById(id);
    }

    @Override
    public Optional<Incident> findUnresolvedByRule(UUID alertRuleId) {
        return entityManager.createQuery("select i from Incident i where i.alertRuleId = :rule "
                        + "and i.status <> com.nexus.api.incident.domain.model.IncidentStatus.RESOLVED", Incident.class)
                .setParameter("rule", alertRuleId)
                .getResultStream().findFirst();
    }

    @Override
    public Optional<Incident> findUnresolvedByAlert(UUID organizationId, String fingerprint) {
        return entityManager.createQuery("select i from Incident i where i.organizationId = :org "
                        + "and i.alertFingerprint = :fp "
                        + "and i.status <> com.nexus.api.incident.domain.model.IncidentStatus.RESOLVED", Incident.class)
                .setParameter("org", organizationId)
                .setParameter("fp", fingerprint)
                .getResultStream().findFirst();
    }

    @Override
    public Optional<Incident> findUnresolvedByAutomation(UUID projectId, UUID automationId, UUID environmentId) {
        return entityManager.createQuery("select i from Incident i where i.projectId = :project "
                        + "and i.automationId = :automation and i.environmentId = :environment "
                        + "and i.status <> com.nexus.api.incident.domain.model.IncidentStatus.RESOLVED "
                        + "order by i.openedAt desc, i.id desc", Incident.class)
                .setParameter("project", projectId)
                .setParameter("automation", automationId)
                .setParameter("environment", environmentId)
                .setMaxResults(1)
                .getResultStream().findFirst();
    }

    @Override
    public boolean changeStatus(UUID id, long expectedVersion, IncidentStatus to, Instant now) {
        Timestamp at = Timestamp.from(now);
        String target = to.name();
        int updated = jdbc.update("""
                UPDATE incidents SET status = ?, version = version + 1, updated_at = ?,
                       acknowledged_at = CASE WHEN ? = 'ACKNOWLEDGED' THEN COALESCE(acknowledged_at, ?::timestamptz)
                                              ELSE acknowledged_at END,
                       mitigated_at = CASE WHEN ? = 'MITIGATED' THEN COALESCE(mitigated_at, ?::timestamptz)
                                           WHEN ? = 'INVESTIGATING' THEN NULL
                                           ELSE mitigated_at END,
                       resolved_at = CASE WHEN ? = 'RESOLVED' THEN ?::timestamptz END
                WHERE id = ? AND version = ?""",
                target, at, target, at, target, at, target, target, at, id, expectedVersion);
        return updated == 1;
    }

    @Override
    public void appendTimeline(UUID incidentId, TimelineEntry e) {
        jdbc.update("INSERT INTO incident_timeline (id, incident_id, kind, from_status, to_status, note, metric_value, "
                        + "actor_id, occurred_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                e.id(), incidentId, e.kind().name(), e.from() == null ? null : e.from().name(),
                e.to() == null ? null : e.to().name(), e.note(), e.metricValue(), e.actorId(),
                Timestamp.from(e.occurredAt()));
    }

    @Override
    public List<TimelineEntry> timeline(UUID incidentId, Keyset after, int fetchSize) {
        String sql = "SELECT id, kind, from_status, to_status, note, metric_value, actor_id, occurred_at "
                + "FROM incident_timeline WHERE incident_id = ?"
                + (after == null ? "" : " AND (occurred_at, id) > (?, ?)")
                + " ORDER BY occurred_at, id LIMIT ?";
        Object[] args = after == null
                ? new Object[] {incidentId, fetchSize}
                : new Object[] {incidentId, Timestamp.from(after.timestamp()), after.id(), fetchSize};
        return jdbc.query(sql, (rs, i) -> new TimelineEntry(rs.getObject(1, UUID.class),
                TimelineKind.valueOf(rs.getString(2)), status(rs.getString(3)), status(rs.getString(4)),
                rs.getString(5), rs.getBigDecimal(6), rs.getObject(7, UUID.class), rs.getTimestamp(8).toInstant()),
                args);
    }

    @Override
    public List<Incident> findPage(UUID projectId, boolean unresolvedOnly, Keyset after, int fetchSize) {
        String jpql = "select i from Incident i where i.projectId = :projectId"
                + (unresolvedOnly ? " and i.status <> com.nexus.api.incident.domain.model.IncidentStatus.RESOLVED" : "")
                + KeysetJpql.after("i", "openedAt", true, after)
                + KeysetJpql.orderBy("i", "openedAt", true);
        return KeysetJpql.bind(entityManager.createQuery(jpql, Incident.class).setParameter("projectId", projectId),
                after, fetchSize).getResultList();
    }

    private static IncidentStatus status(String raw) {
        return raw == null ? null : IncidentStatus.valueOf(raw);
    }
}
