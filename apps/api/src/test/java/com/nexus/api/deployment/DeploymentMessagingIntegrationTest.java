package com.nexus.api.deployment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.nexus.api.deployment.infrastructure.messaging.DeploymentSubscriptionConfig;
import com.nexus.api.shared.infrastructure.outbox.OutboxRelay;
import com.nexus.api.support.AbstractPostgresIntegrationTest;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.containers.RabbitMQContainer;
import tools.jackson.databind.ObjectMapper;

/**
 * ROADMAP 8.2 as written: command -> outbox -> RabbitMQ -> worker -> steps.
 * With messaging on, the runner is a broker subscriber ({@value DeploymentSubscriptionConfig#QUEUE})
 * and NOT a local relay consumer: here the relay only publishes.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class DeploymentMessagingIntegrationTest extends AbstractPostgresIntegrationTest {

    static final RabbitMQContainer RABBIT = new RabbitMQContainer("rabbitmq:4.1.4-management-alpine");

    static {
        RABBIT.start();
    }

    @DynamicPropertySource
    static void broker(DynamicPropertyRegistry registry) {
        registry.add("nexus.messaging.enabled", () -> "true");
        registry.add("spring.rabbitmq.listener.simple.auto-startup", () -> "true");
        registry.add("spring.rabbitmq.host", RABBIT::getHost);
        registry.add("spring.rabbitmq.port", RABBIT::getAmqpPort);
        registry.add("spring.rabbitmq.username", RABBIT::getAdminUsername);
        registry.add("spring.rabbitmq.password", RABBIT::getAdminPassword);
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
    private RabbitAdmin rabbitAdmin;

    @Test
    void aDeploymentTravelsThroughTheBrokerToTheWorkerAndRollsBack() throws Exception {
        String owner = login("o-" + UUID.randomUUID() + "@example.com");
        String org = id(call(post("/organizations"), Map.of("name", "A", "slug", "mq-" + UUID.randomUUID().toString()
                .substring(0, 8)), owner));
        String project = id(call(post("/projects"), Map.of("organizationId", org, "name", "P", "key", "MQD"), owner));
        String env = id(call(post("/projects/" + project + "/environments"), Map.of("name", "prod", "tier",
                "PRODUCTION"), owner));
        String base = "/projects/" + project + "/environments/" + env + "/deployments";

        // The worker is a broker consumer - not the relay calling it locally (which would also pass).
        java.util.Properties queue = rabbitAdmin.getQueueProperties(DeploymentSubscriptionConfig.QUEUE);
        assertThat(queue).as("queue %s declared", DeploymentSubscriptionConfig.QUEUE).isNotNull();
        assertThat((Integer) queue.get(RabbitAdmin.QUEUE_CONSUMER_COUNT)).isPositive();

        String good = requestAndAwait(base, "1.0.0", owner, "SUCCEEDED");
        String bad = requestAndAwait(base, "1.1.0+fail-verify", owner, "ROLLED_BACK");

        assertThat(jdbc.queryForObject("SELECT rollback_target_id FROM deployments WHERE id = ?::uuid", UUID.class, bad))
                .isEqualTo(UUID.fromString(good));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM deployment_transitions WHERE deployment_id = ?::uuid",
                Integer.class, bad)).isEqualTo(7);
        // Every event of THESE two deployments was delivered to the runner exactly once (ADR-028):
        // 6 for the success, 7 for the rollback. Eventually: reaching a terminal status does not mean
        // the event ANNOUNCING it has been delivered yet (CI caught 12 of 13) - drain until it is.
        long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        int delivered = deliveredTo(good, bad);
        while (delivered < 13 && System.nanoTime() < deadline) {
            relay.drainAll();
            Thread.sleep(100);
            delivered = deliveredTo(good, bad);
        }
        assertThat(delivered).isEqualTo(13);
    }

    /** Runner deliveries of events whose payload names one of these deployments (other tests share the table). */
    private int deliveredTo(String... deploymentIds) {
        return jdbc.queryForObject("SELECT count(*) FROM processed_events p JOIN outbox_events o ON o.id = p.event_id "
                + "WHERE p.consumer = 'DeploymentRunner' AND o.payload->>'deploymentId' = ANY (?::text[])",
                Integer.class, (Object) deploymentIds);
    }

    /** The relay publishes to the broker; each step the worker commits writes the next outbox row. */
    private String requestAndAwait(String base, String release, String bearer, String expected) throws Exception {
        MockHttpServletResponse accepted = call(post(base), Map.of("release", release), bearer);
        assertThat(accepted.getStatus()).as(accepted.getContentAsString()).isEqualTo(202);
        String id = objectMapper.readTree(accepted.getContentAsString()).get("id").asString();
        long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        String status = "QUEUED";
        while (!status.equals(expected) && System.nanoTime() < deadline) {
            relay.drainAll();
            Thread.sleep(100);
            status = jdbc.queryForObject("SELECT status FROM deployments WHERE id = ?::uuid", String.class, id);
        }
        assertThat(status).isEqualTo(expected);
        return id;
    }

    private String login(String email) throws Exception {
        call(post("/auth/register"), Map.of("email", email, "password", "s3cret1234", "displayName", "A"), null);
        return "Bearer " + objectMapper.readTree(call(post("/auth/login"), Map.of("email", email, "password",
                "s3cret1234"), null).getContentAsString()).get("accessToken").asString();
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

    private String id(MockHttpServletResponse r) throws Exception {
        assertThat(r.getStatus()).as(r.getContentAsString()).isBetween(200, 299);
        return objectMapper.readTree(r.getContentAsString()).get("id").asString();
    }
}
