package com.nexus.api.shared.infrastructure.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.nexus.api.issue.application.event.IssueCreated;
import com.nexus.api.shared.application.event.IntegrationEvent;
import com.nexus.api.shared.application.event.IntegrationEventConsumer;
import com.nexus.api.shared.infrastructure.outbox.OutboxRelay;
import com.nexus.api.shared.security.TenantContext;
import com.nexus.api.support.AbstractPostgresIntegrationTest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.rabbitmq.RabbitMQContainer;
import tools.jackson.databind.ObjectMapper;

/** ROADMAP 5.2 / ADR-027: outbox -> RabbitMQ -> subscriber, against a real broker. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class MessagingIntegrationTest extends AbstractPostgresIntegrationTest {

    static final RabbitMQContainer RABBIT = new RabbitMQContainer("rabbitmq:4.1.4-management-alpine");

    static {
        RABBIT.start();
    }

    static final String QUEUE = "test.probe";
    static final String TAP = "test.tap";

    @DynamicPropertySource
    static void broker(DynamicPropertyRegistry registry) {
        registry.add("nexus.messaging.enabled", () -> "true");
        registry.add("spring.rabbitmq.listener.simple.auto-startup", () -> "true");
        registry.add("spring.rabbitmq.host", RABBIT::getHost);
        registry.add("spring.rabbitmq.port", RABBIT::getAmqpPort);
        registry.add("spring.rabbitmq.username", RABBIT::getAdminUsername);
        registry.add("spring.rabbitmq.password", RABBIT::getAdminPassword);
    }

    /**
     * Reacts ONLY to titles starting "MQ-" (other test classes' events also reach the broker when
     * this class drains the shared outbox): "MQ-FLAKY-" fails the first 2 deliveries, "MQ-FAIL-"
     * always fails; counts deliveries per eventId.
     */
    static class Probe implements IntegrationEventConsumer {
        final Map<UUID, AtomicInteger> deliveries = new ConcurrentHashMap<>();
        final Map<UUID, UUID> tenants = new ConcurrentHashMap<>();

        @Override
        public Set<Class<? extends IntegrationEvent>> consumes() {
            return Set.of(IssueCreated.class);
        }

        @Override
        public void consume(IntegrationEvent event, UUID eventId) {
            IssueCreated created = (IssueCreated) event;
            if (!created.title().startsWith("MQ-")) {
                return;
            }
            int n = deliveries.computeIfAbsent(eventId, k -> new AtomicInteger()).incrementAndGet();
            TenantContext.current().ifPresent(t -> tenants.put(eventId, t));
            if (created.title().startsWith("MQ-FAIL-") || (created.title().startsWith("MQ-FLAKY-") && n <= 2)) {
                throw new IllegalStateException("probe failure " + n);
            }
        }
    }

    @TestConfiguration
    static class Subscriptions {
        @Bean
        Probe probe() {
            return new Probe();
        }

        @Bean
        EventSubscription probeSubscription(Probe probe) {
            return new EventSubscription(QUEUE, List.of("issue.IssueCreated"), probe, 3, Duration.ofMillis(200));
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
    private RabbitTemplate rabbit;

    @Autowired
    private AmqpAdmin admin;

    @Autowired
    private Probe probe;

    private String owner;
    private UUID ownerId;
    private UUID org;
    private UUID project;

    @BeforeEach
    void setUp() throws Exception {
        relay.drainAll();
        admin.declareQueue(new Queue(TAP, false, false, true));
        admin.declareBinding(BindingBuilder.bind(new Queue(TAP)).to(new TopicExchange(EventTopology.EXCHANGE))
                .with("#"));
        admin.purgeQueue(TAP, false);
        admin.purgeQueue(EventTopology.deadLetterQueue(QUEUE), false);
        String email = "mq-" + UUID.randomUUID() + "@example.com";
        call(post("/auth/register"), Map.of("email", email, "password", "s3cret1234", "displayName", "M"), null);
        owner = "Bearer " + objectMapper.readTree(call(post("/auth/login"),
                Map.of("email", email, "password", "s3cret1234"), null).getContentAsString()).get("accessToken").asString();
        ownerId = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", UUID.class, email);
        org = id(call(post("/organizations"), Map.of("name", "M", "slug", "m-" + suffix()), owner));
        project = id(call(post("/projects"), Map.of("organizationId", org, "name", "P", "key", "MQX"), owner));
        relay.drainAll();
        admin.purgeQueue(TAP, false);
    }

    @Test
    void theRelayPublishesAPersistentConfirmedMessageCarryingIdTypeAndContext() throws Exception {
        UUID issue = createIssue("MQ-OK-publish");
        UUID eventId = eventOf(issue);
        relay.drainAll();

        Message message = rabbit.receive(TAP, 5_000);
        assertThat(message).isNotNull();
        MessageProperties props = message.getMessageProperties();
        assertThat(props.getMessageId()).isEqualTo(eventId.toString());
        assertThat(props.getType()).isEqualTo("IssueCreated");
        assertThat(props.getReceivedRoutingKey()).isEqualTo("issue.IssueCreated");
        assertThat(props.getReceivedDeliveryMode()).isEqualTo(MessageDeliveryMode.PERSISTENT);
        assertThat(props.getHeaders()).containsEntry(EventTopology.HEADER_TENANT, org.toString())
                .containsEntry(EventTopology.HEADER_ACTOR, ownerId.toString());
        assertThat(new String(message.getBody(), StandardCharsets.UTF_8)).contains(issue.toString());
        assertThat(jdbc.queryForObject("SELECT published_at IS NOT NULL FROM outbox_events WHERE id = ?", Boolean.class,
                eventId)).isTrue();
    }

    @Test
    void theSubscriberGetsTheEventOnceWithTheTenantReplayed() throws Exception {
        UUID eventId = eventOf(createIssue("MQ-OK-consume"));
        relay.drainAll();
        await(() -> probe.deliveries.containsKey(eventId));
        Thread.sleep(500);
        assertThat(probe.deliveries.get(eventId)).hasValue(1);
        assertThat(probe.tenants.get(eventId)).isEqualTo(org);
    }

    @Test
    void theSameMessageDeliveredTwiceHasItsEffectOnce() throws Exception {
        UUID eventId = eventOf(createIssue("MQ-OK-duplicate"));
        relay.drainAll();
        Message original = rabbit.receive(TAP, 5_000);
        await(() -> probe.deliveries.containsKey(eventId));
        // Deliberate duplicate (ADR-028): the very same message published again.
        rabbit.send(EventTopology.EXCHANGE, "issue.IssueCreated", original);
        Thread.sleep(1_500);
        assertThat(probe.deliveries.get(eventId)).hasValue(1);
    }

    @Test
    void notificationsTravelThroughTheBrokerQueueNotTheLocalRelay() throws Exception {
        String memberEmail = "mq-m-" + UUID.randomUUID() + "@example.com";
        call(post("/auth/register"), Map.of("email", memberEmail, "password", "s3cret1234", "displayName", "Q"), null);
        UUID memberId = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", UUID.class, memberEmail);
        id(call(post("/organizations/" + org + "/members"), Map.of("email", memberEmail, "role", "MEMBER"), owner),
                "userId");
        assertThat(call(patch("/projects/" + project
                + "/visibility"), Map.of("visibility", "ORGANIZATION"), owner).getStatus()).isEqualTo(200);
        UUID issue = createIssue("MQ-OK-notify");
        assertThat(call(put("/issues/" + issue + "/assignee"), Map.of("assigneeId", memberId, "expectedVersion", 0), owner)
                .getStatus()).isEqualTo(200);
        relay.drainAll();

        await(() -> jdbc.queryForObject("SELECT count(*) FROM notifications WHERE recipient_id = ? AND issue_id = ?",
                Integer.class, memberId, issue) == 1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM processed_events WHERE consumer = 'NotificationConsumer' "
                + "AND event_id = (SELECT id FROM outbox_events WHERE event_type = 'IssueAssigned' "
                + "AND payload->>'issueId' = ?)", Integer.class, issue.toString())).isEqualTo(1);
    }

    @Test
    void aFailingConsumerIsRetriedThroughTheRetryQueueUntilItSucceeds() throws Exception {
        UUID eventId = eventOf(createIssue("MQ-FLAKY-retry"));
        relay.drainAll();
        await(() -> probe.deliveries.containsKey(eventId) && probe.deliveries.get(eventId).get() >= 3);
        Thread.sleep(800);
        assertThat(probe.deliveries.get(eventId)).hasValue(3);
        assertThat(deadLetterIds()).doesNotContain(eventId.toString());
    }

    @Test
    void missingRetryQueueRetainsTheOriginalUntilItCanBeForwarded() throws Exception {
        String retry = EventTopology.retryQueue(QUEUE, Duration.ofMillis(200));   // the first retry's queue
        assertThat(admin.deleteQueue(retry)).isTrue();
        UUID eventId;
        try {
            eventId = eventOf(createIssue("MQ-FAIL-missing-retry"));
            relay.drainAll();
            await(() -> probe.deliveries.getOrDefault(eventId, new AtomicInteger()).get() >= 2);
        } finally {
            admin.declareQueue(QueueBuilder.durable(retry).ttl(200)
                    .deadLetterExchange("").deadLetterRoutingKey(QUEUE).build());
        }
        assertThat(awaitDeadLetter(eventId.toString())).isNotNull();
    }

    @Test
    void aConsumerThatKeepsFailingEndsInTheDeadLetterQueue() throws Exception {
        UUID eventId = eventOf(createIssue("MQ-FAIL-dlq"));
        relay.drainAll();
        Message dead = awaitDeadLetter(eventId.toString());
        assertThat(dead.getMessageProperties().getHeaders()).containsEntry(EventTopology.HEADER_ATTEMPT, 4)
                .containsEntry(EventTopology.HEADER_FAILURE, "IllegalStateException");
        assertThat(probe.deliveries.get(eventId)).hasValue(3);
    }

    @Test
    void anUnreadableMessageGoesToTheDeadLetterQueueAtOnce() {
        MessageProperties props = new MessageProperties();
        props.setMessageId(UUID.randomUUID().toString());
        props.setType("NoSuchEvent");
        rabbit.send(EventTopology.EXCHANGE, "issue.IssueCreated", new Message("{}".getBytes(StandardCharsets.UTF_8), props));
        Message dead = rabbit.receive(EventTopology.deadLetterQueue(QUEUE), 10_000);
        assertThat(dead).isNotNull();
        assertThat(dead.getMessageProperties().getHeaders().get(EventTopology.HEADER_FAILURE).toString())
                .startsWith("poison:");
    }

    @Test
    void aBrokerOutageDelaysEventsNeverKillsThemAndLeavesTheApiHealthy() throws Exception {
        UUID eventId = eventOf(createIssue("MQ-OK-outage"));
        RABBIT.getDockerClient().pauseContainerCmd(RABBIT.getContainerId()).exec();
        try {
            relay.drainAll();
            Map<String, Object> row = jdbc.queryForMap("SELECT attempts, dead_at, published_at, last_error, "
                    + "available_at > now() AS waiting FROM outbox_events WHERE id = ?", eventId);
            assertThat(row).containsEntry("attempts", 0).containsEntry("last_error", "BrokerUnavailableException")
                    .containsEntry("waiting", true);
            assertThat(row.get("dead_at")).isNull();
            assertThat(row.get("published_at")).isNull();
            assertThat(call(get("/actuator/health"), null, null).getStatus()).as("API health during the outage")
                    .isEqualTo(200);
        } finally {
            RABBIT.getDockerClient().unpauseContainerCmd(RABBIT.getContainerId()).exec();
        }
        jdbc.update("UPDATE outbox_events SET available_at = now() WHERE id = ?", eventId);
        await(() -> {
            relay.drainAll();
            return Boolean.TRUE.equals(jdbc.queryForObject("SELECT published_at IS NOT NULL FROM outbox_events "
                    + "WHERE id = ?", Boolean.class, eventId));
        });
        await(() -> probe.deliveries.containsKey(eventId));
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void aBrokerOutageIsLoggedOnceNotOncePerEvent(CapturedOutput output) throws Exception {
        // Chaos F6 (ADR-066): one WARN per event per retry was 3,226 lines in a 60 s outage.
        // A delivery that succeeds first: no outage state carried over from another test.
        UUID warm = eventOf(createIssue("MQ-OK-once-0"));
        await(() -> {
            relay.drainAll();
            return Boolean.TRUE.equals(jdbc.queryForObject("SELECT published_at IS NOT NULL FROM outbox_events "
                    + "WHERE id = ?", Boolean.class, warm));
        });
        UUID first = eventOf(createIssue("MQ-OK-once-1"));
        UUID second = eventOf(createIssue("MQ-OK-once-2"));
        RABBIT.getDockerClient().pauseContainerCmd(RABBIT.getContainerId()).exec();
        try {
            relay.drainAll();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE id IN (?, ?) "
                    + "AND last_error = 'BrokerUnavailableException'", Integer.class, first, second)).isEqualTo(2);
        } finally {
            RABBIT.getDockerClient().unpauseContainerCmd(RABBIT.getContainerId()).exec();
        }
        assertThat(output.getOut().split("outbox: broker unavailable", -1)).as("one WARN for the outage").hasSize(2);
        jdbc.update("UPDATE outbox_events SET available_at = now() WHERE id IN (?, ?)", first, second);
        await(() -> {
            relay.drainAll();
            return output.getOut().contains("outbox: broker available again");
        });
        assertThat(output.getOut()).doesNotContain("retried in PT15S");
    }

    // --- helpers

    private java.util.List<String> deadLetterIds() {
        java.util.List<String> ids = new java.util.ArrayList<>();
        Message m;
        while ((m = rabbit.receive(EventTopology.deadLetterQueue(QUEUE), 200)) != null) {
            ids.add(m.getMessageProperties().getMessageId());
        }
        return ids;
    }

    /** The dead letter of THIS event, ignoring others that share the queue. */
    private Message awaitDeadLetter(String messageId) throws InterruptedException {
        Instant deadline = Instant.now().plusSeconds(15);
        while (Instant.now().isBefore(deadline)) {
            Message m = rabbit.receive(EventTopology.deadLetterQueue(QUEUE), 500);
            if (m != null && messageId.equals(m.getMessageProperties().getMessageId())) {
                return m;
            }
        }
        throw new AssertionError("no dead letter for " + messageId);
    }

    private static void await(BooleanSupplier condition) throws InterruptedException {
        Instant deadline = Instant.now().plusSeconds(30);
        while (!condition.getAsBoolean()) {
            if (Instant.now().isAfter(deadline)) {
                throw new AssertionError("condition not met within 30 s");
            }
            Thread.sleep(100);
        }
    }

    private UUID createIssue(String title) throws Exception {
        return id(call(post("/issues"), Map.of("projectId", project, "title", title), owner));
    }

    private UUID eventOf(UUID issue) {
        return jdbc.queryForObject("SELECT id FROM outbox_events WHERE event_type = 'IssueCreated' "
                + "AND payload->>'issueId' = ?", UUID.class, issue.toString());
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

    private UUID id(MockHttpServletResponse r, String field) throws Exception {
        assertThat(r.getStatus()).as(r.getContentAsString()).isBetween(200, 299);
        return UUID.fromString(objectMapper.readTree(r.getContentAsString()).get(field).asString());
    }

    private UUID id(MockHttpServletResponse r) throws Exception {
        assertThat(r.getStatus()).as(r.getContentAsString()).isBetween(200, 299);
        return UUID.fromString(objectMapper.readTree(r.getContentAsString()).get("id").asString());
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
