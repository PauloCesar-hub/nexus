package com.nexus.api.shared.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nexus.api.support.AbstractPostgresIntegrationTest;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * ROADMAP 12.6 / ADR-060 against the real database. The Flyway used here is built FROM the
 * application's Flyway bean (same connections, same transactional-lock setting) plus the
 * production callbacks (db/callback), with test migrations in a schema of their own.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class MigrationLockTimeoutIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired
    private DataSource dataSource;
    @Autowired
    private Flyway applicationFlyway;
    @Autowired
    private JdbcTemplate jdbc;

    private Flyway flyway(String target) {
        return flyway(target, Map.of());
    }

    private Flyway flyway(String target, Map<String, String> overrides) {
        return Flyway.configure()
                .configuration(applicationFlyway.getConfiguration())
                .schemas("lockprobe")
                .defaultSchema("lockprobe")
                .locations("classpath:db/callback", "classpath:db/locktest")
                .placeholders(Map.of("lockTimeout", "1s"))
                .configuration(overrides)
                .target(target)
                .load();
    }

    private ScheduledExecutorService canceller;

    @BeforeEach
    void startWatchdog() {
        dropProbeSchema();
        // A regression (no lock_timeout) must FAIL, not hang: a blocked JDBC call ignores JUnit's
        // interrupt. Any statement touching the probe schema that waits over 20 s is cancelled.
        canceller = Executors.newSingleThreadScheduledExecutor();
        canceller.scheduleWithFixedDelay(() -> jdbc.queryForList("SELECT pg_cancel_backend(pid) FROM pg_stat_activity "
                + "WHERE pid <> pg_backend_pid() AND state = 'active' AND query ILIKE '%lockprobe%' "
                + "AND now() - query_start > interval '20 seconds'"), 5, 5, TimeUnit.SECONDS);
    }

    @AfterEach
    void stopWatchdog() {
        canceller.shutdownNow();
        dropProbeSchema();
    }

    private void dropProbeSchema() {
        jdbc.execute("DROP SCHEMA IF EXISTS lockprobe CASCADE");
    }

    @Test
    void flywayHasItsOwnConnectionsNotTheApplicationPool() throws SQLException {
        DataSource flywaySource = applicationFlyway.getConfiguration().getDataSource();
        assertThat(flywaySource).isNotSameAs(dataSource);
        assertThat(flywaySource.isWrapperFor(HikariDataSource.class)).isFalse();
        assertThat(applicationFlyway.getConfiguration().isBaselineOnMigrate()).isFalse();
        assertThat(applicationFlyway.getConfiguration().isCleanDisabled()).isTrue();
    }

    @Test
    void aBlockedMigrationGivesUpAfterTheLockTimeoutInsteadOfQueueing() throws Exception {
        flyway("1").migrate();
        ScheduledExecutorService watchdog = Executors.newSingleThreadScheduledExecutor();
        try (Connection holder = dataSource.getConnection()) {
            holder.setAutoCommit(false);
            try (Statement s = holder.createStatement()) {
                s.execute("LOCK TABLE lockprobe.t IN ACCESS SHARE MODE");   // e.g. a long-running report
            }
            // If the timeout does NOT apply, release the lock after 30 s: the test then fails on time
            // instead of hanging (a blocked JDBC call ignores JUnit's interrupt).
            watchdog.schedule(() -> {
                try {
                    holder.rollback();
                } catch (SQLException ignored) {
                    // the test already finished with it
                }
            }, 30, TimeUnit.SECONDS);
            long started = System.nanoTime();
            Throwable failure = null;
            try {
                flyway("2").migrate();
            } catch (RuntimeException e) {
                failure = e;
            }
            Duration took = Duration.ofNanos(System.nanoTime() - started);
            assertThat(failure).as("migration behind a lock").isNotNull();
            assertThat(failure).hasStackTraceContaining("lock timeout");
            assertThat(took).isLessThan(Duration.ofSeconds(10));
            holder.rollback();
        } finally {
            watchdog.shutdownNow();
        }

        flyway("2").migrate();                                      // nothing in the way: it goes through
        assertThat(jdbc.queryForObject("SELECT count(*) FROM information_schema.columns "
                + "WHERE table_schema = 'lockprobe' AND table_name = 't' AND column_name = 'c'", Long.class)).isOne();
        assertEveryPooledConnectionHasTheDefaultLockTimeout();
    }

    @Test
    void aConcurrentIndexMigrationRunsOutsideATransaction() throws Exception {
        flyway("3").migrate();
        assertThat(jdbc.queryForObject("SELECT indisvalid FROM pg_index i JOIN pg_class c ON c.oid = i.indexrelid "
                + "WHERE c.relname = 'ix_lockprobe_c'", Boolean.class)).isTrue();
        assertEveryPooledConnectionHasTheDefaultLockTimeout();
    }

    /** Why application.yml turns the transactional lock OFF: with it, the index waits for Flyway itself. */
    @Test
    void withFlywaysDefaultTransactionalLockAConcurrentIndexCannotFinish() {
        flyway("2").migrate();
        long started = System.nanoTime();
        assertThatThrownBy(() -> flyway("3", Map.of("flyway.postgresql.transactional.lock", "true")).migrate())
                .hasStackTraceContaining("lock timeout");   // the watchdog would say "canceling statement due to user request"
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(10));
    }

    /** Borrows EVERY connection of the application's pool at once: none may carry a migration setting. */
    private void assertEveryPooledConnectionHasTheDefaultLockTimeout() throws Exception {
        int size = dataSource.unwrap(HikariDataSource.class).getMaximumPoolSize();
        List<Connection> borrowed = new ArrayList<>();
        try {
            for (int i = 0; i < size; i++) {
                Connection c = dataSource.getConnection();
                borrowed.add(c);
                try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery("SHOW lock_timeout")) {
                    rs.next();
                    assertThat(rs.getString(1)).as("lock_timeout of pooled connection %d", i).isEqualTo("0");
                }
            }
        } finally {
            for (Connection c : borrowed) {
                c.close();
            }
        }
    }
}
