package com.nexus.api.issue.infrastructure.persistence;

import com.nexus.api.issue.domain.model.AssignedIssues;
import com.nexus.api.issue.domain.model.IssueGlance;
import com.nexus.api.issue.domain.model.IssuePriority;
import com.nexus.api.issue.domain.model.IssueStatus;
import com.nexus.api.issue.domain.repository.IssueOverviewRepository;
import com.nexus.api.shared.infrastructure.persistence.UuidArrays;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** The SQL is public so that OverviewPlansIntegrationTest can EXPLAIN exactly what runs (ADR-069). */
@Repository
public class IssueOverviewRepositoryAdapter implements IssueOverviewRepository {

    /** An index-only scan of idx_issues_project_status (V34). */
    public static final String COUNT_BY_STATUS = "SELECT status, count(*) FROM issues "
            + "WHERE project_id = ANY (?) AND deleted_at IS NULL GROUP BY status";

    /**
     * MATERIALIZED on purpose: the person's issues first (idx_issues_assignee), the projects after.
     * Otherwise PostgreSQL also scans every visible project in idx_issues_project_status (30x slower).
     */
    public static final String OPEN_ASSIGNED = """
            WITH own AS MATERIALIZED (
                SELECT id, project_id, number, title, status, priority, updated_at FROM issues
                WHERE assignee_id = ? AND deleted_at IS NULL AND status NOT IN ('DONE', 'CANCELLED'))
            SELECT id, project_id, number, title, status, priority, updated_at, count(*) OVER () AS total
            FROM own WHERE project_id = ANY (?)
            ORDER BY updated_at DESC, id DESC LIMIT ?""";

    /** A few rows per project from idx_issues_project_updated, then the newest of those. */
    public static final String RECENTLY_UPDATED = """
            SELECT i.* FROM unnest(?) AS p(id)
            CROSS JOIN LATERAL (
                SELECT id, project_id, number, title, status, priority, updated_at FROM issues
                WHERE project_id = p.id AND deleted_at IS NULL
                ORDER BY updated_at DESC, id DESC LIMIT ?) i
            ORDER BY i.updated_at DESC, i.id DESC LIMIT ?""";

    private final JdbcTemplate jdbc;

    public IssueOverviewRepositoryAdapter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Map<IssueStatus, Long> countByStatus(Collection<UUID> projectIds) {
        Map<IssueStatus, Long> counts = new EnumMap<>(IssueStatus.class);
        jdbc.query(COUNT_BY_STATUS, ps -> UuidArrays.bind(ps, 1, projectIds),
                rs -> {
                    counts.put(IssueStatus.valueOf(rs.getString(1)), rs.getLong(2));
                });
        return counts;
    }

    @Override
    public AssignedIssues openAssignedTo(UUID userId, Collection<UUID> projectIds, int limit) {
        List<IssueGlance> newest = new ArrayList<>();
        long[] total = {0};
        jdbc.query(OPEN_ASSIGNED, ps -> {
            ps.setObject(1, userId);
            UuidArrays.bind(ps, 2, projectIds);
            ps.setInt(3, limit);
        }, rs -> {
            newest.add(glance(rs));
            total[0] = rs.getLong("total");
        });
        return new AssignedIssues(total[0], newest);
    }

    @Override
    public List<IssueGlance> recentlyUpdated(Collection<UUID> projectIds, int limit) {
        return jdbc.query(RECENTLY_UPDATED, ps -> {
            UuidArrays.bind(ps, 1, projectIds);
            ps.setInt(2, limit);
            ps.setInt(3, limit);
        }, (rs, row) -> glance(rs));
    }

    private static IssueGlance glance(ResultSet rs) throws SQLException {
        return new IssueGlance(rs.getObject("id", UUID.class), rs.getObject("project_id", UUID.class),
                rs.getInt("number"), rs.getString("title"), IssueStatus.valueOf(rs.getString("status")),
                IssuePriority.valueOf(rs.getString("priority")), rs.getTimestamp("updated_at").toInstant());
    }
}
