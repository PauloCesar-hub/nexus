package com.nexus.api.shared.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.nexus.api.shared.infrastructure.outbox.OutboxRelay;
import com.nexus.api.support.AbstractPostgresIntegrationTest;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/** ROADMAP 5.5 / ADR-030: the same artifact as an api-only or a worker-only instance. */
class RuntimeRolesIntegrationTest {

    static UUID pendingEvent(JdbcTemplate jdbc) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO outbox_events (id, event_type, payload, occurred_at) VALUES (?, 'LoggedIn', ?::jsonb, now())",
                id, "{\"userId\":\"" + UUID.randomUUID() + "\",\"occurredAt\":\"" + Instant.now() + "\"}");
        return id;
    }

    static boolean published(JdbcTemplate jdbc, UUID id) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT published_at IS NOT NULL FROM outbox_events WHERE id = ?",
                Boolean.class, id));
    }

    @Nested
    @SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
    @AutoConfigureMockMvc
    class WorkerOnly extends AbstractPostgresIntegrationTest {

        @DynamicPropertySource
        static void roles(DynamicPropertyRegistry registry) {
            registry.add("nexus.runtime.roles", () -> "worker");
            registry.add("nexus.outbox.relay.enabled", () -> "true");
            // The test drives the relay itself: with the real scheduler running too, it raced the
            // manual poll() - our event could be claimed by the scheduler and not yet committed
            // when the assertion ran (seen on CI). One run at startup, then not for an hour.
            registry.add("nexus.outbox.relay.poll-interval", () -> "1h");
        }

        @Autowired
        private MockMvc mockMvc;

        @Autowired
        private OutboxRelay relay;

        @Autowired
        private JdbcTemplate jdbc;

        @Test
        void servesHealthProbesAndNothingElse() throws Exception {
            assertThat(mockMvc.perform(get("/actuator/health")).andReturn().getResponse().getStatus()).isEqualTo(200);
            assertThat(mockMvc.perform(get("/actuator/health/readiness")).andReturn().getResponse().getStatus())
                    .isEqualTo(200);
            assertThat(mockMvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andReturn().getResponse().getStatus()).as("not even public routes").isEqualTo(404);
            assertThat(mockMvc.perform(get("/me")).andReturn().getResponse().getStatus()).isEqualTo(404);
        }

        @Test
        void relaysTheOutbox() {
            // poll() handles one batch (100), oldest first. Other test classes leave events
            // pending in the shared database (their relay is off) - simulated here with 150 older
            // ones. Without draining them first, ours sits beyond the batch: the order-dependent
            // failure seen on CI, now deterministic.
            for (int i = 0; i < 150; i++) {
                pendingEvent(jdbc);
            }
            jdbc.update("UPDATE outbox_events SET created_at = now() - interval '1 hour', "
                    + "available_at = now() - interval '1 hour' WHERE published_at IS NULL AND dead_at IS NULL");
            relay.drainAll();
            UUID id = pendingEvent(jdbc);
            // The scheduler's startup run (fixedDelay fires once immediately) may still be going and
            // may claim OUR event: our poll() then skips it (leased) and the other thread commits it
            // a moment later. The property is "a worker-only instance delivers the outbox" - so
            // assert delivery within a deadline, whichever relay thread does it.
            long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(10);
            while (!published(jdbc, id) && System.nanoTime() < deadline) {
                relay.poll();   // what the scheduler calls
                pause();
            }
            assertThat(published(jdbc, id)).isTrue();
        }

        private static void pause() {
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
    }

    @Nested
    @SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
    @AutoConfigureMockMvc
    class ApiOnly extends AbstractPostgresIntegrationTest {

        @DynamicPropertySource
        static void roles(DynamicPropertyRegistry registry) {
            registry.add("nexus.runtime.roles", () -> "api");
            registry.add("nexus.outbox.relay.enabled", () -> "true");   // the role still wins
        }

        @Autowired
        private MockMvc mockMvc;

        @Autowired
        private OutboxRelay relay;

        @Autowired
        private JdbcTemplate jdbc;

        @Test
        void servesTheApiButNeverRelays() throws Exception {
            assertThat(mockMvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andReturn().getResponse().getStatus()).as("API is served").isEqualTo(400);
            UUID id = pendingEvent(jdbc);
            relay.poll();
            assertThat(published(jdbc, id)).as("an api-only instance leaves delivery to the workers").isFalse();
            relay.drainAll();   // clean up for other tests
        }
    }
}
