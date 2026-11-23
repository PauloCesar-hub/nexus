package com.nexus.api;

import com.nexus.api.support.AbstractPostgresIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Sprint 0 smoke test: the application context must start against a real
 * PostgreSQL instance with Flyway migrations applied cleanly.
 */
@SpringBootTest
class NexusApplicationTests extends AbstractPostgresIntegrationTest {

    @Test
    void contextLoads() {
        // If Flyway migrations fail, or the context fails to wire up, this
        // test fails. That's the whole point of it existing.
    }
}
