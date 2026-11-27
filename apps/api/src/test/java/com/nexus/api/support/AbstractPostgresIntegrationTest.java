package com.nexus.api.support;

import org.junit.jupiter.api.Tag;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Base class for any integration test that needs a real PostgreSQL
 * instance. Extracted after the third test class needed the identical
 * Testcontainers setup - the "singleton container" pattern documented by
 * Testcontainers itself: one container per JVM test run, shared by every
 * subclass, instead of one per test class.
 *
 * <p>Deliberately not H2: several things in {@code V1__init.sql}
 * ({@code gen_random_uuid()}, {@code JSONB}, {@code CHECK} constraints) are
 * Postgres-specific, and a passing H2 test here would be lying about
 * whether the schema actually works.
 *
 * <p>Started once in a {@code static} initializer and never stopped
 * explicitly (Testcontainers' Ryuk sidecar removes it when the JVM exits).
 * Do NOT use {@code @Testcontainers}/{@code @Container} here: that extension
 * stops the container after each test class, while Spring's test-context
 * cache keeps the old context (and its datasource URL/port) alive for the
 * next class - every class after the first then fails with "connection
 * refused" (observed on the first real run, Phase 0.3).
 *
 * <p>{@code @Tag("integration")} is inherited by every subclass; CI's unit job
 * runs {@code -Dgroups=!integration} and its integration job runs
 * {@code -Dgroups=integration}, so an untagged Testcontainers test would
 * silently land in the wrong job.
 */
@Tag("integration")
public abstract class AbstractPostgresIntegrationTest {

    // Never closed on purpose: one container for the whole JVM; Ryuk removes it at exit (see above).
    @SuppressWarnings("resource")
    static final PostgreSQLContainer postgres =
            // Postgres 16 + pgvector (V30, ADR-054), the same image as docker compose.
            new PostgreSQLContainer(DockerImageName.parse("pgvector/pgvector:0.8.1-pg16")
                    .asCompatibleSubstituteFor("postgres"))
                    .withDatabaseName("nexus")
                    .withUsername("nexus")
                    .withPassword("nexus_test")
                    // Spring's test-context cache keeps every context alive (about 26 in a full
                    // run), each with a Hikari pool of up to 10 that shrinks only after 10 idle
                    // minutes. The default max_connections (100) was exhausted in about 1 CI run
                    // in 10 ("FATAL: sorry, too many clients already", 15 contexts failing to
                    // start). fsync=off is Testcontainers' default command, kept.
                    .withCommand("postgres", "-c", "fsync=off", "-c", "max_connections=400");

    /**
     * SMTP sink for account e-mails (ADR-019), same singleton pattern. Tests
     * read what was "sent" through {@link Mailpit}.
     */
    @SuppressWarnings("resource")
    static final GenericContainer<?> mailpit = new GenericContainer<>("axllent/mailpit:v1.34.0")
            .withExposedPorts(1025, 8025);

    static {
        postgres.start();
        mailpit.start();
    }

    protected static Mailpit mailpit() {
        return new Mailpit("http://" + mailpit.getHost() + ":" + mailpit.getMappedPort(8025));
    }

    /**
     * The shared containers' connection properties, for tests that start a SECOND
     * application instance themselves (ROADMAP 6.2: two instances, one database).
     */
    protected static java.util.Map<String, Object> infrastructureProperties() {
        return java.util.Map.of(
                "spring.datasource.url", postgres.getJdbcUrl(),
                "spring.datasource.username", postgres.getUsername(),
                "spring.datasource.password", postgres.getPassword(),
                "spring.mail.host", mailpit.getHost(),
                "spring.mail.port", mailpit.getMappedPort(1025));
    }

    @DynamicPropertySource
    static void datasourceProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.mail.host", mailpit::getHost);
        registry.add("spring.mail.port", () -> mailpit.getMappedPort(1025));
    }
}
