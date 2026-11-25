package com.nexus.api.shared.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.nexus.api.shared.infrastructure.outbox.OutboxRelay;
import com.nexus.api.support.AbstractPostgresIntegrationTest;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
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
 * ROADMAP 9.2 / ADR-045 with a real broker: request -> outbox -> RabbitMQ -> subscriber
 * is ONE trace. The broker delivery span is a child of the outbox delivery span that
 * published it, which is a child of the request's span. Also covers the broker path of
 * 9.1: the subscriber's span carries the event's id, user and tenant.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@Import(BrokerTracePropagationIntegrationTest.Capture.class)
class BrokerTracePropagationIntegrationTest extends AbstractPostgresIntegrationTest {

    static final RabbitMQContainer RABBIT = new RabbitMQContainer("rabbitmq:4.1.4-management-alpine");
    static final List<SpanData> SPANS = new CopyOnWriteArrayList<>();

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

    @TestConfiguration
    static class Capture {
        @Bean
        SpanExporter capturingExporter() {
            return new SpanExporter() {
                @Override
                public CompletableResultCode export(Collection<SpanData> spans) {
                    SPANS.addAll(spans);
                    return CompletableResultCode.ofSuccess();
                }

                @Override
                public CompletableResultCode flush() {
                    return CompletableResultCode.ofSuccess();
                }

                @Override
                public CompletableResultCode shutdown() {
                    return CompletableResultCode.ofSuccess();
                }
            };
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
    private SdkTracerProvider tracerProvider;

    @Test
    void aRequestItsOutboxDeliveryAndTheBrokerSubscriberAreOneTrace() throws Exception {
        String email = "brk-" + UUID.randomUUID() + "@example.com";
        String bearer = login(email);
        String user = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", UUID.class, email).toString();
        String org = id(call(post("/organizations"), Map.of("name", "O", "slug", "brk-" + UUID.randomUUID()
                .toString().substring(0, 8)), bearer));
        String project = id(call(post("/projects"), Map.of("organizationId", org, "name", "P", "key", "BRK"), bearer));
        call(post("/issues"), Map.of("projectId", project, "title", "traced"), bearer);
        String eventId = jdbc.queryForObject("SELECT id::text FROM outbox_events WHERE event_type = 'IssueCreated' "
                + "AND tenant_id = ?::uuid", String.class, org);
        String requestTrace = jdbc.queryForObject("SELECT trace_parent FROM outbox_events WHERE id = ?::uuid",
                String.class, eventId).split("-")[1];

        relay.drainAll();   // publishes to RabbitMQ; the notification subscription consumes IssueCreated

        SpanData published = awaitSpan(s -> eventId.equals(attr(s, "nexus.event_id"))
                && "outbox".equals(attr(s, "transport")));
        SpanData consumed = awaitSpan(s -> eventId.equals(attr(s, "nexus.event_id"))
                && "broker".equals(attr(s, "transport")));

        assertThat(published.getTraceId()).isEqualTo(requestTrace);
        assertThat(consumed.getTraceId()).as("the subscriber continues the request's trace").isEqualTo(requestTrace);
        assertThat(consumed.getParentSpanId()).as("child of the delivery that published it")
                .isEqualTo(published.getSpanId());
        assertThat(attr(consumed, "user.id")).isEqualTo(user);
        assertThat(attr(consumed, "nexus.tenant_id")).isEqualTo(org);
        assertThat(attr(consumed, "event.type")).isEqualTo("IssueCreated");
    }

    private static String attr(SpanData s, String key) {
        return s.getAttributes().get(AttributeKey.stringKey(key));
    }

    private SpanData awaitSpan(Predicate<SpanData> match) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (System.nanoTime() < deadline) {
            tracerProvider.forceFlush().join(5, TimeUnit.SECONDS);
            for (SpanData s : SPANS) {
                if (match.test(s)) {
                    return s;
                }
            }
            relay.drainAll();
        }
        throw new AssertionError("no matching span among " + SPANS.size() + " exported");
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
