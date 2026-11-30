package com.nexus.api.project;

import static org.assertj.core.api.Assertions.assertThat;

import com.nexus.api.support.AbstractPostgresIntegrationTest;
import com.nexus.api.support.TestFlyway;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

/**
 * ADR-014's migration promise, executed for real: a project that existed
 * before V6 becomes ORGANIZATION (nobody loses access), while the column
 * default for new rows is PRIVATE. Runs the real migration files against a
 * throw-away schema, stopping at V5 to plant an "old" project first.
 */
@SpringBootTest
class VisibilityMigrationIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired
    private DataSource dataSource;

    @Test
    void existingProjectsBecomeOrganizationWideAndTheDefaultIsPrivate() {
        String schema = "v6_check_" + System.nanoTime();
        SingleConnectionDataSource own = TestFlyway.connection(infrastructureProperties(), schema);
        try {
            flyway(schema, "5").migrate();
            JdbcTemplate jdbc = new JdbcTemplate(own);
            jdbc.update("INSERT INTO users (id, email, password_hash, display_name) VALUES "
                    + "('00000000-0000-0000-0000-000000000001', 'old@example.com', 'x', 'Old')");
            jdbc.update("INSERT INTO organizations (id, name, slug) VALUES "
                    + "('00000000-0000-0000-0000-000000000002', 'Old', 'old-org')");
            jdbc.update("INSERT INTO projects (id, organization_id, name, key) VALUES "
                    + "('00000000-0000-0000-0000-000000000003', '00000000-0000-0000-0000-000000000002', 'Old', 'OLD')");

            flyway(schema, "latest").migrate();

            assertThat(jdbc.queryForObject("SELECT visibility FROM projects WHERE key = 'OLD'", String.class))
                    .isEqualTo("ORGANIZATION");
            assertThat(jdbc.queryForObject("SELECT column_default FROM information_schema.columns WHERE table_schema = ? "
                    + "AND table_name = 'projects' AND column_name = 'visibility'", String.class, schema))
                    .startsWith("'PRIVATE'");
        } finally {
            own.destroy();
            new JdbcTemplate(dataSource).execute("DROP SCHEMA IF EXISTS " + schema + " CASCADE");
        }
    }

    private Flyway flyway(String schema, String target) {
        return TestFlyway.configure(dataSource, schema).locations("classpath:db/migration")
                .target(target).load();
    }
}
