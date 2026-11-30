package com.nexus.api.deployment.infrastructure.persistence;

import com.nexus.api.deployment.domain.model.DeploymentGlance;
import com.nexus.api.deployment.domain.model.DeploymentStatus;
import com.nexus.api.deployment.domain.repository.DeploymentOverviewRepository;
import com.nexus.api.shared.infrastructure.persistence.UuidArrays;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** The SQL is public so that OverviewPlansIntegrationTest can EXPLAIN exactly what runs (ADR-069). */
@Repository
public class DeploymentOverviewRepositoryAdapter implements DeploymentOverviewRepository {

    /** A few rows per environment from idx_deployments_environment_created, then the newest of those. */
    public static final String LATEST = """
            SELECT d.id, e.project_id, e.id AS environment_id, e.name, d.release, d.status, d.created_at
            FROM environments e
            CROSS JOIN LATERAL (
                SELECT id, release, status, created_at FROM deployments
                WHERE environment_id = e.id ORDER BY created_at DESC, id DESC LIMIT ?) d
            WHERE e.project_id = ANY (?) AND e.archived_at IS NULL
            ORDER BY d.created_at DESC, d.id DESC LIMIT ?""";

    private final JdbcTemplate jdbc;

    public DeploymentOverviewRepositoryAdapter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<DeploymentGlance> latest(Collection<UUID> projectIds, int limit) {
        return jdbc.query(LATEST, ps -> {
            ps.setInt(1, limit);
            UuidArrays.bind(ps, 2, projectIds);
            ps.setInt(3, limit);
        }, (rs, row) -> new DeploymentGlance(rs.getObject("id", UUID.class), rs.getObject("project_id", UUID.class),
                rs.getObject("environment_id", UUID.class), rs.getString("name"), rs.getString("release"),
                DeploymentStatus.valueOf(rs.getString("status")), rs.getTimestamp("created_at").toInstant()));
    }
}
