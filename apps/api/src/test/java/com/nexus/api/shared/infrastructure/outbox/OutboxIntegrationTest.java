package com.nexus.api.shared.infrastructure.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.nexus.api.issue.application.event.IssueCreated;
import com.nexus.api.shared.application.event.IntegrationEvent;
import com.nexus.api.shared.application.event.IntegrationEventConsumer;
import com.nexus.api.shared.security.AuthenticatedPrincipal;
import com.nexus.api.shared.security.CurrentPrincipalHolder;
import com.nexus.api.shared.security.TenantContext;
import com.nexus.api.support.AbstractPostgresIntegrationTest;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** ROADMAP 5.1 / ADR-025: transactional outbox and its relay. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class OutboxIntegrationTest extends AbstractPostgresIntegrationTest {

    /** Consumes IssueCreated; titles drive it: "FAIL-" throws, "COUNT-" counts deliveries per eventId. */
    static class ProbeConsumer implements IntegrationEventConsumer {
        final Map<UUID, AtomicInteger> deliveries = new ConcurrentHashMap<>();
        final JdbcTemplate jdbc;

        ProbeConsumer(JdbcTemplate jdbc) {
            this.jdbc = jdbc;
        }

        volatile UUID lastTenant;
        volatile UUID lastActor;

        @Override
        public Set<Class<? extends IntegrationEvent>> consumes() {
            return Set.of(IssueCreated.class);
        }

        @Override
        public void consume(IntegrationEvent event, UUID eventId) {
            IssueCreated created = (IssueCreated) event;
            lastTenant = TenantContext.current().orElse(null);
            lastActor = CurrentPrincipalHolder.get().map(AuthenticatedPrincipal::userId).orElse(null);
            if (created.title().startsWith("FAIL-")) {
                deliveries.computeIfAbsent(eventId, ignored -> new AtomicInteger()).incrementAndGet();
                // A partial effect BEFORE failing: it must be rolled back with the delivery.
                jdbc.update("UPDATE issues SET title = 'PARTIAL-EFFECT' WHERE id = ?", created.issueId());
                throw new IllegalStateException("probe failure");
            }
            if (created.title().startsWith("COUNT-")) {
                deliveries.computeIfAbsent(eventId, k -> new AtomicInteger()).incrementAndGet();
            }
        }
    }

    @TestConfiguration
    static class Probes {
        @Bean
        ProbeConsumer probeConsumer(JdbcTemplate jdbc) {
            return new ProbeConsumer(jdbc);
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private OutboxRelay relay;

    @Autowired
    private ProbeConsumer probe;

    @Autowired
    private IntegrationEventTypes types;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private String owner;
    private UUID ownerId;
    private UUID org;
    private UUID project;

    @BeforeEach
    void setUp() throws Exception {
        relay.drainAll();   // start from an empty backlog
        String email = "ob-" + UUID.randomUUID() + "@example.com";
        call(post("/auth/register"), Map.of("email", email, "password", "s3cret1234", "displayName", "O"), null);
        owner = "Bearer " + json(call(post("/auth/login"), Map.of("email", email, "password", "s3cret1234"), null))
                .get("accessToken").asString();
        ownerId = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", UUID.class, email);
        org = id(call(post("/organizations"), Map.of("name", "O", "slug", "o-" + suffix()), owner));
        project = id(call(post("/projects"), Map.of("organizationId", org, "name", "P", "key", "OBX"), owner));
    }

    @Test
    void theEventIsWrittenWithTheChangeAndCarriesTheRequestContext() throws Exception {
        UUID issue = createIssue("plain");
        Map<String, Object> row = jdbc.queryForMap("SELECT event_type, tenant_id, actor_id, payload->>'issueId' AS issue "
                + "FROM outbox_events WHERE payload->>'issueId' = ?", issue.toString());
        assertThat(row).containsEntry("event_type", "IssueCreated").containsEntry("tenant_id", org)
                .containsEntry("actor_id", ownerId).containsEntry("issue", issue.toString());
    }

    @Test
    void aRolledBackChangeLeavesNoEvent() throws Exception {
        jdbc.execute("CREATE FUNCTION test_refuse_issue_audit() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN "
                + "IF NEW.type = 'ISSUE_CREATED' THEN RAISE EXCEPTION 'down'; END IF; RETURN NEW; END; $$");
        jdbc.execute("CREATE TRIGGER test_refuse_issue_audit BEFORE INSERT ON audit_events "
                + "FOR EACH ROW EXECUTE FUNCTION test_refuse_issue_audit()");
        try {
            int before = count("SELECT count(*) FROM outbox_events WHERE event_type = 'IssueCreated'");
            assertThat(call(post("/issues"), Map.of("projectId", project, "title", "t"), owner).getStatus()).isEqualTo(500);
            assertThat(count("SELECT count(*) FROM outbox_events WHERE event_type = 'IssueCreated'")).isEqualTo(before);
        } finally {
            jdbc.execute("DROP TRIGGER test_refuse_issue_audit ON audit_events");
            jdbc.execute("DROP FUNCTION test_refuse_issue_audit()");
        }
    }

    @Test
    void deliveryReplaysTheRequestContextAndHappensOnce() throws Exception {
        UUID issue = createIssue("COUNT-once");
        UUID eventId = eventOf(issue);
        assertThat(relay.drainAll()).isPositive();
        assertThat(relay.drainAll()).isZero();

        assertThat(probe.deliveries.get(eventId)).hasValue(1);
        assertThat(probe.lastTenant).isEqualTo(org);
        assertThat(probe.lastActor).isEqualTo(ownerId);
        assertThat(jdbc.queryForObject("SELECT published_at IS NOT NULL FROM outbox_events WHERE id = ?", Boolean.class,
                eventId)).isTrue();
        assertThat(TenantContext.current()).as("context cleared after delivery").isEmpty();
    }

    @Test
    void aFailingConsumerIsRetriedWithBackoffThenDeclaredDead() throws Exception {
        UUID issue = createIssue("FAIL-retry");
        UUID eventId = eventOf(issue);
        relay.drainAll();
        assertThat(jdbc.queryForObject("SELECT title FROM issues WHERE id = ?", String.class, issue))
                .as("a failed delivery commits none of its effects").isEqualTo("FAIL-retry");
        Map<String, Object> first = jdbc.queryForMap("SELECT attempts, last_error, published_at, dead_at, "
                + "available_at > now() AS backed_off FROM outbox_events WHERE id = ?", eventId);
        assertThat(first).containsEntry("attempts", 1).containsEntry("last_error", "IllegalStateException")
                .containsEntry("backed_off", true);
        assertThat(first.get("published_at")).isNull();
        assertThat(first.get("dead_at")).isNull();
        assertThat(relay.drainAll()).as("not due yet").isZero();

        jdbc.update("UPDATE outbox_events SET attempts = 9, available_at = now() WHERE id = ?", eventId);
        relay.drainAll();
        assertThat(jdbc.queryForObject("SELECT dead_at IS NOT NULL AND attempts = 10 FROM outbox_events WHERE id = ?",
                Boolean.class, eventId)).isTrue();
        jdbc.update("UPDATE outbox_events SET available_at = now() WHERE id = ?", eventId);
        assertThat(relay.drainAll()).as("dead rows are never retried automatically").isZero();
    }

    @Test
    void aFailedDeliveryKeepsItsReservationUntilBackoffIsRecorded() throws Exception {
        relay.drainAll();
        UUID eventId = eventOf(createIssue("FAIL-multi-relay"));
        var gap = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        var transactionCount = new AtomicInteger();
        var delayed = new TransactionTemplate(transactionManager) {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                if (transactionCount.incrementAndGet() == 3) {
                    gap.countDown();
                    try {
                        if (!resume.await(10, TimeUnit.SECONDS)) {
                            throw new IllegalStateException("probe timed out waiting for other relay");
                        }
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException(interrupted);
                    }
                }
                return super.execute(action);
            }
        };
        var first = new OutboxRelay(jdbc, delayed, types, List.of(probe),
                new org.springframework.beans.factory.support.StaticListableBeanFactory()
                        .getBeanProvider(com.nexus.api.shared.infrastructure.messaging.EventBroker.class),
                new org.springframework.beans.factory.support.StaticListableBeanFactory()
                        .getBeanProvider(com.nexus.api.shared.infrastructure.messaging.EventSubscription.class),
                new com.nexus.api.shared.infrastructure.idempotency.ProcessedEvents(jdbc),
                new com.nexus.api.shared.config.RuntimeRoles("api,worker"),
                true, 1, 10, Duration.ofDays(7));
        try (ExecutorService worker = Executors.newSingleThreadExecutor()) {
            var inFlight = worker.submit(first::drain);
            try {
                assertThat(gap.await(10, TimeUnit.SECONDS)).isTrue();
                relay.drain();
            } finally {
                resume.countDown();
            }
            inFlight.get(15, TimeUnit.SECONDS);
        }
        int deliveries = probe.deliveries.get(eventId).get();
        int attempts = jdbc.queryForObject("SELECT attempts FROM outbox_events WHERE id = ?", Integer.class, eventId);
        assertThat(deliveries).isEqualTo(1);
        assertThat(attempts).isEqualTo(1);
    }

    @Test
    void aRedeliveredEventIsSkippedByConsumersThatAlreadyProcessedIt() throws Exception {
        UUID eventId = eventOf(createIssue("COUNT-dup"));
        relay.drainAll();
        // Deliberate duplicate (ADR-028): the same row delivered again, e.g. after a lease expired.
        jdbc.update("UPDATE outbox_events SET published_at = NULL, available_at = now() WHERE id = ?", eventId);
        relay.drainAll();

        assertThat(probe.deliveries.get(eventId)).as("effects happen once").hasValue(1);
        assertThat(jdbc.queryForObject("SELECT published_at IS NOT NULL FROM outbox_events WHERE id = ?", Boolean.class,
                eventId)).as("the duplicate still completes").isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM processed_events WHERE event_id = ? AND consumer = ?",
                Integer.class, eventId, "ProbeConsumer")).isEqualTo(1);
    }

    @Test
    void anUnreadableEventIsDeadAtOnce() {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO outbox_events (id, event_type, payload, occurred_at) VALUES (?, 'NoSuchEvent', '{}', now())",
                id);
        relay.drainAll();
        assertThat(jdbc.queryForObject("SELECT last_error FROM outbox_events WHERE id = ? AND dead_at IS NOT NULL",
                String.class, id)).startsWith("poison:");
    }

    @Test
    void twoRelaysDrainingTogetherDeliverEveryEventExactlyOnce() throws Exception {
        List<UUID> events = new java.util.ArrayList<>();
        for (int i = 0; i < 40; i++) {
            events.add(eventOf(createIssue("COUNT-race-" + i)));
        }
        CyclicBarrier startLine = new CyclicBarrier(2);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<Integer>> runs = List.of(
                    pool.submit(() -> {
                        startLine.await(10, TimeUnit.SECONDS);
                        return relay.drainAll();
                    }),
                    pool.submit(() -> {
                        startLine.await(10, TimeUnit.SECONDS);
                        return relay.drainAll();
                    }));
            for (Future<Integer> run : runs) {
                run.get(60, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }
        for (UUID event : events) {
            assertThat(probe.deliveries.get(event)).as("deliveries of %s", event).hasValue(1);
        }
    }

    @Test
    void deliveredRowsArePurgedAfterTheRetentionDeadOnesAreKept() {
        UUID old = UUID.randomUUID();
        UUID dead = UUID.randomUUID();
        jdbc.update("INSERT INTO outbox_events (id, event_type, payload, occurred_at, published_at) "
                + "VALUES (?, 'IssueCreated', '{}', now(), now() - interval '8 days')", old);
        jdbc.update("INSERT INTO outbox_events (id, event_type, payload, occurred_at, dead_at) "
                + "VALUES (?, 'IssueCreated', '{}', now() - interval '30 days', now() - interval '30 days')", dead);
        relay.purgeDelivered();
        assertThat(count("SELECT count(*) FROM outbox_events WHERE id = '" + old + "'")).isZero();
        assertThat(count("SELECT count(*) FROM outbox_events WHERE id = '" + dead + "'")).isEqualTo(1);
    }

    // --- helpers

    private UUID createIssue(String title) throws Exception {
        return id(call(post("/issues"), Map.of("projectId", project, "title", title), owner));
    }

    private UUID eventOf(UUID issue) {
        return jdbc.queryForObject("SELECT id FROM outbox_events WHERE event_type = 'IssueCreated' "
                + "AND payload->>'issueId' = ?", UUID.class, issue.toString());
    }

    private int count(String sql) {
        return jdbc.queryForObject(sql, Integer.class);
    }

    private MockHttpServletResponse call(MockHttpServletRequestBuilder request, Object body, String bearer)
            throws Exception {
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(body));
        }
        if (bearer != null) {
            request.header(HttpHeaders.AUTHORIZATION, bearer);
        }
        return mockMvc.perform(request).andReturn().getResponse();
    }

    private UUID id(MockHttpServletResponse r) throws Exception {
        assertThat(r.getStatus()).as(r.getContentAsString()).isBetween(200, 299);
        return UUID.fromString(json(r).get("id").asString());
    }

    private JsonNode json(MockHttpServletResponse r) throws Exception {
        return objectMapper.readTree(r.getContentAsString());
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
