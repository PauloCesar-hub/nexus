package com.nexus.api.support.rls;

import static org.assertj.core.api.Assertions.assertThat;

import com.nexus.api.shared.security.TenantContext;
import com.nexus.api.support.AbstractPostgresIntegrationTest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** PROTOTYPE (threat model R1): run with -Dnexus.test.rls=true. Every query here has NO tenant filter. */
@EnabledIfSystemProperty(named = "nexus.test.rls", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class RlsPrototypeIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private TransactionTemplate tx;

    private final UUID mine = UUID.randomUUID();
    private final UUID theirs = UUID.randomUUID();

    /** Written as the owner: the application's role may only see one tenant at a time. */
    @BeforeEach
    void oneRuleInEachOfTwoOrganizations() throws SQLException {
        Map<String, Object> admin = infrastructureProperties();
        try (Connection c = DriverManager.getConnection((String) admin.get("spring.datasource.url"),
                (String) admin.get("spring.datasource.username"), (String) admin.get("spring.datasource.password"));
             Statement sql = c.createStatement()) {
            UUID user = UUID.randomUUID();
            sql.execute("INSERT INTO users (id, email, password_hash, display_name) VALUES ('" + user + "', '" + user
                    + "@example.com', 'x', 'x')");
            for (UUID org : new UUID[] {mine, theirs}) {
                UUID project = UUID.randomUUID();
                sql.execute("INSERT INTO organizations (id, name, slug) VALUES ('" + org + "', 'x', 'r" + org + "')");
                sql.execute("INSERT INTO projects (id, organization_id, name, key) VALUES ('" + project + "', '" + org
                        + "', 'x', 'RLS')");
                sql.execute("INSERT INTO alert_rules (id, organization_id, project_id, metric, comparator, threshold, "
                        + "severity, created_by) VALUES (gen_random_uuid(), '" + org + "', '" + project
                        + "', 'm', 'GT', 1, 'SEV1', '" + user + "')");
            }
        }
    }

    @AfterEach
    void clear() {
        TenantContext.clear();
    }

    @Test
    void theApplicationIsNeitherASuperuserNorTheOwner() {
        assertThat(jdbc.queryForMap("SELECT current_user AS role, rolsuper, rolbypassrls, "
                + "(SELECT tableowner <> current_user FROM pg_tables WHERE tablename = 'alert_rules') AS not_owner "
                + "FROM pg_roles WHERE rolname = current_user"))
                .containsEntry("role", "nexus_app").containsEntry("rolsuper", false)
                .containsEntry("rolbypassrls", false).containsEntry("not_owner", true);
    }

    @Test
    void theTenantCanArriveInTheMiddleOfATransaction() {
        tx.executeWithoutResult(status -> {
            assertThat(visible()).as("before the access check").isEqualTo(new Seen(0, 0));
            TenantContext.enter(mine);
            assertThat(visible()).as("after it").isEqualTo(new Seen(1, 0));
        });
    }

    @Test
    void nothingStaysOnThePooledConnectionsAfterCommitOrRollback() {
        for (int i = 0; i < 30; i++) {   // more than the pool holds
            boolean rollback = i % 2 == 0;
            TenantContext.enter(mine);
            tx.executeWithoutResult(status -> {
                assertThat(visible()).isEqualTo(new Seen(1, 0));
                if (rollback) {
                    status.setRollbackOnly();
                }
            });
            TenantContext.clear();
            assertThat(tx.<Seen>execute(status -> visible())).as("the next request, no tenant").isEqualTo(new Seen(0, 0));
        }
    }

    @Test
    void aWorkerThreadMovesFromOneTenantToTheNext() {
        for (UUID tenant : new UUID[] {mine, theirs, mine}) {
            TenantContext.enter(tenant);
            assertThat(tx.<Seen>execute(status -> visible()))
                    .isEqualTo(tenant.equals(mine) ? new Seen(1, 0) : new Seen(0, 1));
            TenantContext.clear();
        }
    }

    @Test
    void aRollbackToASavepointDoesNotLoseTheTenant() {
        tx.executeWithoutResult(status -> {
            jdbc.queryForObject("SELECT 1", Integer.class);
            // Straight on the connection: the JPA transaction manager has no savepoints.
            java.sql.Savepoint savepoint = jdbc.execute((Connection c) -> c.setSavepoint());
            TenantContext.enter(mine);
            assertThat(visible()).isEqualTo(new Seen(1, 0));
            jdbc.execute((Connection c) -> {
                c.rollback(savepoint);   // also undoes the set_config
                return null;
            });
            assertThat(visible()).as("sent again").isEqualTo(new Seen(1, 0));
        });
    }

    /** Fails closed, but a read outside a transaction would silently find nothing. */
    @Test
    void withoutATransactionNoRowIsVisibleEvenWithATenant() {
        TenantContext.enter(mine);
        assertThat(visible()).isEqualTo(new Seen(0, 0));
    }

    @Test
    void oneTransactionCostsOneExtraRoundTrip() {
        TenantContext.enter(mine);
        long before = TenantSettingDataSource.ROUND_TRIPS.get();
        tx.executeWithoutResult(status -> {
            for (int i = 0; i < 5; i++) {
                visible();
            }
        });
        assertThat(TenantSettingDataSource.ROUND_TRIPS.get() - before).isEqualTo(1);
    }

    private record Seen(long mine, long theirs) {
    }

    private Seen visible() {
        return jdbc.queryForObject("SELECT count(*) FILTER (WHERE organization_id = ?), "
                + "count(*) FILTER (WHERE organization_id = ?) FROM alert_rules",
                (rs, row) -> new Seen(rs.getLong(1), rs.getLong(2)), mine, theirs);
    }
}
