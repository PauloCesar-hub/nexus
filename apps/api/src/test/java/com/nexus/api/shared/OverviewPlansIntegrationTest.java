package com.nexus.api.shared;

import static org.assertj.core.api.Assertions.assertThat;

import com.nexus.api.deployment.infrastructure.persistence.DeploymentOverviewRepositoryAdapter;
import com.nexus.api.issue.infrastructure.persistence.IssueOverviewRepositoryAdapter;
import com.nexus.api.shared.infrastructure.persistence.UuidArrays;
import com.nexus.api.support.AbstractPostgresIntegrationTest;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementSetter;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * ADR-069: the overview queries use their indexes at a realistic volume, with nothing disabled in
 * the planner. Everything is inserted in ONE transaction that is rolled back.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class OverviewPlansIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PlatformTransactionManager transactions;

    @Test
    void everyOverviewQueryUsesItsIndex() {
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            tx.setRollbackOnly();
            UUID user = UUID.randomUUID();
            UUID org = UUID.randomUUID();
            jdbc.update("INSERT INTO users (id, email, password_hash, display_name) VALUES (?, ?, 'x', 'plans')",
                    user, "plans-" + user + "@example.com");
            jdbc.update("INSERT INTO organizations (id, name, slug) VALUES (?, 'plans', ?)", org, "plans-" + org);
            jdbc.update("INSERT INTO projects (organization_id, name, key, visibility, created_at, updated_at) "
                    + "SELECT ?, 'p', 'P' || g, 'ORGANIZATION', now(), now() FROM generate_series(1, 200) g", org);
            jdbc.update("INSERT INTO issues (project_id, number, title, description, status, priority, creator_id, "
                    + "assignee_id, created_at, updated_at) SELECT p.id, g, 'issue', repeat('text ', 40), "
                    + "(ARRAY['BACKLOG', 'TODO', 'DONE'])[1 + g % 3], 'LOW', ?::uuid, "
                    + "CASE WHEN g = 1 THEN ?::uuid END, now(), now() - g * interval '1 minute' "
                    + "FROM projects p, generate_series(1, 200) g WHERE p.organization_id = ?::uuid", user, user, org);
            jdbc.update("INSERT INTO environments (id, organization_id, project_id, name, tier, created_at, updated_at) "
                    + "SELECT gen_random_uuid(), organization_id, id, 'staging', 'STAGING', now(), now() "
                    + "FROM projects WHERE organization_id = ?", org);
            jdbc.update("INSERT INTO deployments (id, organization_id, project_id, environment_id, release, status, "
                    + "requested_by, created_at, finished_at) SELECT gen_random_uuid(), organization_id, project_id, id, "
                    + "'bulk', 'FAILED', ?::uuid, now() - g * interval '1 minute', now() "
                    + "FROM environments, generate_series(1, 100) g WHERE organization_id = ?::uuid", user, org);
            for (String table : List.of("projects", "issues", "environments", "deployments")) {
                jdbc.execute("ANALYZE " + table);
            }
            List<UUID> few = jdbc.queryForList(
                    "SELECT id FROM projects WHERE organization_id = ? LIMIT 10", UUID.class, org);
            List<UUID> all = jdbc.queryForList("SELECT id FROM projects WHERE organization_id = ?", UUID.class, org);

            assertThat(plan(IssueOverviewRepositoryAdapter.COUNT_BY_STATUS, ps -> UuidArrays.bind(ps, 1, few)))
                    .contains("idx_issues_project_status").doesNotContain("Seq Scan on issues");
            assertThat(plan(IssueOverviewRepositoryAdapter.OPEN_ASSIGNED, ps -> {
                ps.setObject(1, user);
                UuidArrays.bind(ps, 2, all);
                ps.setInt(3, 10);
            })).contains("idx_issues_assignee")
                    // Not inlined: at 1,000,000 issues, the inlined form also scanned the projects' index.
                    .contains("CTE Scan on own")
                    .doesNotContain("idx_issues_project_status", "Seq Scan on issues");
            assertThat(plan(IssueOverviewRepositoryAdapter.RECENTLY_UPDATED, ps -> limited(ps, all)))
                    .contains("idx_issues_project_updated").doesNotContain("Seq Scan on issues");
            assertThat(plan(DeploymentOverviewRepositoryAdapter.LATEST, ps -> {
                ps.setInt(1, 5);
                UuidArrays.bind(ps, 2, all);
                ps.setInt(3, 5);
            })).contains("idx_deployments_environment_created").doesNotContain("Seq Scan on deployments");
        });
    }

    private static void limited(PreparedStatement ps, List<UUID> projects) throws SQLException {
        UuidArrays.bind(ps, 1, projects);
        ps.setInt(2, 10);
        ps.setInt(3, 10);
    }

    private String plan(String sql, PreparedStatementSetter parameters) {
        return String.join("\n", jdbc.query("EXPLAIN " + sql, parameters, (rs, row) -> rs.getString(1)));
    }
}
