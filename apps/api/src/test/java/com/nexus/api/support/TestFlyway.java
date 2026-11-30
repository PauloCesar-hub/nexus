package com.nexus.api.support;

import java.util.Map;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

/**
 * Flyway for a test that migrates its own schema, with the application's
 * {@code spring.flyway.postgresql.transactional-lock: false} (ADR-060). With Flyway's default,
 * {@code CREATE INDEX CONCURRENTLY} waits for the transaction that holds Flyway's own lock and
 * never finishes: V31, the first such migration, hung the whole suite.
 */
public final class TestFlyway {

    private TestFlyway() {
    }

    public static FluentConfiguration configure(DataSource dataSource, String schema) {
        return Flyway.configure()
                .configuration(Map.of("flyway.postgresql.transactional.lock", "false"))
                .dataSource(dataSource)
                .schemas(schema);
    }

    /**
     * A connection of the test's own, set to {@code schema}. Never run {@code SET search_path} on
     * a pooled connection: it goes back to the pool like that, and the next user (Flyway, or
     * another test) no longer finds the tables and extensions in {@code public}.
     */
    public static SingleConnectionDataSource connection(Map<String, Object> infrastructure, String schema) {
        SingleConnectionDataSource own = new SingleConnectionDataSource(
                (String) infrastructure.get("spring.datasource.url"),
                (String) infrastructure.get("spring.datasource.username"),
                (String) infrastructure.get("spring.datasource.password"), true);
        new JdbcTemplate(own).execute("SET search_path TO " + schema);
        return own;
    }
}
