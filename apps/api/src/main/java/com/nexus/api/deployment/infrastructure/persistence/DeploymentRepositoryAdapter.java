package com.nexus.api.deployment.infrastructure.persistence;

import com.nexus.api.deployment.application.service.DeploymentInProgressException;
import com.nexus.api.deployment.domain.model.Deployment;
import com.nexus.api.deployment.domain.model.DeploymentStatus;
import com.nexus.api.deployment.domain.model.DeploymentStep;
import com.nexus.api.deployment.domain.model.DeploymentTransition;
import com.nexus.api.deployment.domain.repository.DeploymentRepository;
import com.nexus.api.shared.domain.pagination.Keyset;
import com.nexus.api.shared.infrastructure.persistence.KeysetJpql;
import com.nexus.api.shared.infrastructure.persistence.UniqueConstraints;
import jakarta.persistence.EntityManager;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class DeploymentRepositoryAdapter implements DeploymentRepository {

    private final DeploymentJpaRepository jpa;
    private final EntityManager entityManager;
    private final JdbcTemplate jdbc;

    public DeploymentRepositoryAdapter(DeploymentJpaRepository jpa, EntityManager entityManager, JdbcTemplate jdbc) {
        this.jpa = jpa;
        this.entityManager = entityManager;
        this.jdbc = jdbc;
    }

    @Override
    public Deployment insert(Deployment deployment) {
        Deployment saved;
        try {
            saved = jpa.saveAndFlush(deployment);
        } catch (DataIntegrityViolationException ex) {
            if (UniqueConstraints.isViolationOf(ex, "uq_deployments_active_environment")) {
                throw new DeploymentInProgressException();
            }
            throw ex;
        }
        jdbc.update("INSERT INTO deployment_transitions (deployment_id, from_status, to_status, occurred_at) "
                + "VALUES (?, NULL, ?, ?)", saved.id(), saved.status().name(), Timestamp.from(saved.createdAt()));
        return saved;
    }

    /**
     * Always from the database: transitions are SQL updates, so a managed entity in this
     * persistence context could be stale - clear it first.
     */
    @Override
    public Optional<Deployment> findById(UUID id) {
        Deployment cached = entityManager.find(Deployment.class, id);
        if (cached != null) {
            entityManager.detach(cached);
        }
        return jpa.findById(id);
    }

    @Override
    public boolean transition(UUID id, DeploymentStatus from, DeploymentStatus to, DeploymentStep failedStep,
                              UUID rollbackTargetId, Instant now) {
        Timestamp at = Timestamp.from(now);
        int updated = jdbc.update("""
                UPDATE deployments SET status = ?, version = version + 1, updated_at = ?,
                       failed_step = COALESCE(failed_step, ?),
                       rollback_target_id = COALESCE(?, rollback_target_id),
                       started_at = COALESCE(started_at, CASE WHEN ? = 'QUEUED' THEN ?::timestamptz END),
                       finished_at = CASE WHEN ? THEN ?::timestamptz END
                WHERE id = ? AND status = ?""",
                to.name(), at, failedStep == null ? null : failedStep.name(), rollbackTargetId,
                from.name(), at, to.isTerminal(), at, id, from.name());
        if (updated == 0) {
            return false;
        }
        jdbc.update("INSERT INTO deployment_transitions (deployment_id, from_status, to_status, occurred_at) "
                + "VALUES (?, ?, ?, ?)", id, from.name(), to.name(), at);
        return true;
    }

    @Override
    public Optional<DeploymentStatus> lockStatus(UUID id) {
        return jdbc.query("SELECT status FROM deployments WHERE id = ? FOR UPDATE",
                (rs, i) -> DeploymentStatus.valueOf(rs.getString(1)), id).stream().findFirst();
    }

    @Override
    public Optional<Deployment> lastSucceeded(UUID environmentId, UUID excluding) {
        return entityManager.createQuery("select d from Deployment d where d.environmentId = :environmentId "
                        + "and d.status = com.nexus.api.deployment.domain.model.DeploymentStatus.SUCCEEDED "
                        + "and d.id <> :excluding order by d.finishedAt desc, d.id desc", Deployment.class)
                .setParameter("environmentId", environmentId)
                .setParameter("excluding", excluding)
                .setMaxResults(1)
                .getResultStream().findFirst();
    }

    @Override
    public List<Deployment> findPage(UUID environmentId, Keyset after, int fetchSize) {
        String jpql = "select d from Deployment d where d.environmentId = :environmentId"
                + KeysetJpql.after("d", "createdAt", true, after)
                + KeysetJpql.orderBy("d", "createdAt", true);
        return KeysetJpql.bind(entityManager.createQuery(jpql, Deployment.class)
                .setParameter("environmentId", environmentId), after, fetchSize).getResultList();
    }

    @Override
    public List<DeploymentTransition> timeline(UUID deploymentId) {
        return jdbc.query("SELECT from_status, to_status, occurred_at FROM deployment_transitions "
                        + "WHERE deployment_id = ? ORDER BY id",
                (rs, i) -> new DeploymentTransition(
                        rs.getString(1) == null ? null : DeploymentStatus.valueOf(rs.getString(1)),
                        DeploymentStatus.valueOf(rs.getString(2)), rs.getTimestamp(3).toInstant()),
                deploymentId);
    }
}
