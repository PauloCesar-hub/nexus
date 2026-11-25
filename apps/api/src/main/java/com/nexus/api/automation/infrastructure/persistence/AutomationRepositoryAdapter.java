package com.nexus.api.automation.infrastructure.persistence;

import com.nexus.api.automation.domain.model.Automation;
import com.nexus.api.automation.domain.model.AutomationRun;
import com.nexus.api.automation.domain.model.AutomationTrigger;
import com.nexus.api.automation.domain.model.RunOutcome;
import com.nexus.api.automation.domain.repository.AutomationRepository;
import com.nexus.api.shared.domain.pagination.Keyset;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class AutomationRepositoryAdapter implements AutomationRepository {

    private final AutomationJpaRepository jpa;
    private final JdbcTemplate jdbc;

    public AutomationRepositoryAdapter(AutomationJpaRepository jpa, JdbcTemplate jdbc) {
        this.jpa = jpa;
        this.jdbc = jdbc;
    }

    @Override
    public Automation save(Automation automation) {
        return jpa.saveAndFlush(automation);
    }

    @Override
    public Optional<Automation> findById(UUID id) {
        return jpa.findById(id);
    }

    @Override
    public List<Automation> findEnabled(UUID projectId, AutomationTrigger trigger) {
        return jpa.findEnabled(projectId, trigger);
    }

    @Override
    public List<Automation> findByProject(UUID projectId) {
        return jpa.findByProject(projectId);
    }

    @Override
    public long countByProject(UUID projectId) {
        return jpa.countByProjectId(projectId);
    }

    @Override
    public boolean claimRun(UUID runId, UUID automationId, UUID eventId, Instant now) {
        return jdbc.update("INSERT INTO automation_runs (id, automation_id, event_id, outcome, occurred_at) "
                + "VALUES (?, ?, ?, 'DONE', ?) ON CONFLICT (automation_id, event_id) DO NOTHING",
                runId, automationId, eventId, Timestamp.from(now)) == 1;
    }

    @Override
    public void finishRun(UUID runId, RunOutcome outcome, String reason, UUID incidentId) {
        jdbc.update("UPDATE automation_runs SET outcome = ?, reason = ?, incident_id = ? WHERE id = ?",
                outcome.name(), reason, incidentId, runId);
    }

    @Override
    public List<AutomationRun> runs(UUID automationId, Keyset after, int fetchSize) {
        String sql = "SELECT id, automation_id, event_id, outcome, reason, incident_id, occurred_at "
                + "FROM automation_runs WHERE automation_id = ?"
                + (after == null ? "" : " AND (occurred_at, id) < (?, ?)")
                + " ORDER BY occurred_at DESC, id DESC LIMIT ?";
        Object[] args = after == null ? new Object[] {automationId, fetchSize}
                : new Object[] {automationId, Timestamp.from(after.timestamp()), after.id(), fetchSize};
        return jdbc.query(sql, (rs, i) -> new AutomationRun(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                rs.getObject(3, UUID.class), RunOutcome.valueOf(rs.getString(4)), rs.getString(5),
                rs.getObject(6, UUID.class), rs.getTimestamp(7).toInstant()), args);
    }
}
