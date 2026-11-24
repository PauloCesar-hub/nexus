package com.nexus.api.shared.infrastructure.outbox;

import static org.assertj.core.api.Assertions.assertThat;

import com.nexus.api.support.AbstractPostgresIntegrationTest;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** ADR-025: with the relay enabled (production default) the scheduler delivers on its own. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class OutboxSchedulerIntegrationTest extends AbstractPostgresIntegrationTest {

    @DynamicPropertySource
    static void relayOn(DynamicPropertyRegistry registry) {
        registry.add("nexus.outbox.relay.enabled", () -> "true");
        registry.add("nexus.outbox.relay.poll-interval", () -> "100ms");
    }

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void theScheduledRelayDeliversWithoutBeingCalled() throws Exception {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO outbox_events (id, event_type, payload, occurred_at) VALUES (?, 'LoggedIn', ?::jsonb, now())",
                id, "{\"userId\":\"" + UUID.randomUUID() + "\",\"occurredAt\":\"" + Instant.now() + "\"}");
        Instant deadline = Instant.now().plusSeconds(15);
        Boolean published = false;
        while (!Boolean.TRUE.equals(published) && Instant.now().isBefore(deadline)) {
            Thread.sleep(100);
            published = jdbc.queryForObject("SELECT published_at IS NOT NULL FROM outbox_events WHERE id = ?",
                    Boolean.class, id);
        }
        assertThat(published).isTrue();
    }
}
