package com.nexus.api.shared.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.nexus.api.organization.application.service.OrganizationAccessService;
import com.nexus.api.shared.infrastructure.outbox.OutboxRelay;
import com.nexus.api.shared.security.CurrentPrincipalHolder;
import com.nexus.api.support.AbstractPostgresIntegrationTest;
import io.micrometer.core.instrument.MeterRegistry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanKind;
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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.ObjectMapper;

/**
 * ROADMAP 9.1 / ADR-044: a request's log lines AND its server span carry the
 * trace, the user and the tenant; every delivered event gets its own span with
 * its event id, user and tenant - and a delivery timer.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
@Import(RequestContextObservabilityIntegrationTest.Probe.class)
class RequestContextObservabilityIntegrationTest extends AbstractPostgresIntegrationTest {

    static final List<SpanData> SPANS = new CopyOnWriteArrayList<>();

    /** Captures what the SDK exports (Boot adds every SpanExporter bean to the tracer provider). */
    @TestConfiguration
    static class Probe {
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

        @Bean
        ProbeController probeController(OrganizationAccessService organizations) {
            return new ProbeController(organizations);
        }
    }

    /** A test-only endpoint: authenticated (deny-by-default applies), enters the tenant, logs, returns its trace id. */
    @RestController
    static class ProbeController {
        private static final org.slf4j.Logger LOG = LoggerFactory.getLogger(ProbeController.class);
        private final OrganizationAccessService organizations;

        ProbeController(OrganizationAccessService organizations) {
            this.organizations = organizations;
        }

        @GetMapping("/test-observability/{organizationId}")
        Map<String, String> probe(@PathVariable UUID organizationId) {
            UUID caller = CurrentPrincipalHolder.require().userId();
            organizations.getForMember(organizationId, caller);
            LOG.info("observability probe");
            return Map.of("traceId", Span.current().getSpanContext().getTraceId());
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private SdkTracerProvider tracerProvider;

    @Autowired
    private OutboxRelay relay;

    @Autowired
    private MeterRegistry meters;

    @Autowired
    private org.springframework.jdbc.core.JdbcTemplate jdbc;

    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private final Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);

    @BeforeEach
    void captureLogs() {
        logs.start();
        root.addAppender(logs);
        SPANS.clear();
    }

    @AfterEach
    void stopCapturing() {
        root.detachAppender(logs);
    }

    @Test
    void aRequestsLogLinesAndServerSpanCarryTraceUserAndTenant() throws Exception {
        String email = "obs-" + UUID.randomUUID() + "@example.com";
        String bearer = login(email);
        String user = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", UUID.class, email).toString();
        String org = id(call(post("/organizations"), Map.of("name", "O", "slug", "obs-" + UUID.randomUUID()
                .toString().substring(0, 8)), bearer));

        MockHttpServletResponse probe = call(get("/test-observability/" + org), null, bearer);
        assertThat(probe.getStatus()).as(probe.getContentAsString()).isEqualTo(200);
        String traceId = objectMapper.readTree(probe.getContentAsString()).get("traceId").asString();
        assertThat(traceId).matches("[0-9a-f]{32}").isNotEqualTo("0".repeat(32));

        ILoggingEvent line = logs.list.stream().filter(e -> "observability probe".equals(e.getFormattedMessage()))
                .findFirst().orElseThrow();
        Map<String, String> mdc = line.getMDCPropertyMap();
        assertThat(mdc).containsEntry("traceId", traceId).containsEntry("user_id", user)
                .containsEntry("tenant_id", org).containsKey("spanId");

        // Nothing survives into the next unit of work on this thread.
        assertThat(MDC.get("user_id")).isNull();
        assertThat(MDC.get("tenant_id")).isNull();

        SpanData server = awaitSpan(s -> s.getTraceId().equals(traceId)
                && s.getAttributes().get(AttributeKey.stringKey("user.id")) != null);
        assertThat(server.getAttributes().get(AttributeKey.stringKey("user.id"))).isEqualTo(user);
        assertThat(server.getAttributes().get(AttributeKey.stringKey("nexus.tenant_id"))).isEqualTo(org);
    }

    @Test
    void everyDeliveredEventIsAChildSpanOfTheRequestThatWroteItWithItsIdUserTenantAndATimer() throws Exception {
        String email = "obs-" + UUID.randomUUID() + "@example.com";
        String bearer = login(email);
        String user = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", UUID.class, email).toString();
        String org = id(call(post("/organizations"), Map.of("name", "O", "slug", "obs-" + UUID.randomUUID()
                .toString().substring(0, 8)), bearer));
        String project = id(call(post("/projects"), Map.of("organizationId", org, "name", "P", "key", "OBS"), bearer));
        call(post("/issues"), Map.of("projectId", project, "title", "a"), bearer);
        call(post("/issues"), Map.of("projectId", project, "title", "b"), bearer);
        List<String> issueEvents = jdbc.queryForList("SELECT id::text FROM outbox_events WHERE event_type = "
                + "'IssueCreated' AND tenant_id = ?::uuid", String.class, org);
        assertThat(issueEvents).hasSize(2);

        relay.drainAll();

        for (String eventId : issueEvents) {
            SpanData delivery = awaitSpan(s -> eventId.equals(s.getAttributes().get(AttributeKey.stringKey(
                    "nexus.event_id"))));
            assertThat(delivery.getName()).isEqualTo("nexus.event.delivery");
            assertThat(delivery.getAttributes().get(AttributeKey.stringKey("user.id"))).isEqualTo(user);
            assertThat(delivery.getAttributes().get(AttributeKey.stringKey("nexus.tenant_id"))).isEqualTo(org);
            assertThat(delivery.getAttributes().get(AttributeKey.stringKey("event.type"))).isEqualTo("IssueCreated");
        }
        // 9.2: each delivery CONTINUES the trace of the request that wrote the event (traceparent on the row).
        for (String eventId : issueEvents) {
            String traceParent = jdbc.queryForObject("SELECT trace_parent FROM outbox_events WHERE id = ?::uuid",
                    String.class, eventId);
            assertThat(traceParent).matches("00-[0-9a-f]{32}-[0-9a-f]{16}-[0-9a-f]{2}");
            String[] parts = traceParent.split("-");
            SpanData delivery = awaitSpan(s -> eventId.equals(s.getAttributes().get(AttributeKey.stringKey(
                    "nexus.event_id"))));
            assertThat(delivery.getTraceId()).as("same trace as the request").isEqualTo(parts[1]);
            assertThat(delivery.getParentSpanId()).as("child of the span that wrote it").isEqualTo(parts[2]);
            SpanData request = awaitSpan(s -> s.getTraceId().equals(parts[1]) && s.getKind() == SpanKind.SERVER);
            assertThat(request.getAttributes().get(AttributeKey.stringKey("user.id"))).isEqualTo(user);
            // Postgres inside the same trace (datasource-micrometer): statements as CLIENT spans - with the SQL
            // text only, never the bound VALUES (user data must not reach a tracing backend).
            List<SpanData> queries = SPANS.stream().filter(s -> s.getTraceId().equals(parts[1])
                    && s.getKind() == SpanKind.CLIENT && "query".equals(s.getName())).toList();
            assertThat(queries).as("Postgres spans in the request's trace").isNotEmpty();
            assertThat(queries).allSatisfy(q -> assertThat(q.getAttributes().asMap().toString())
                    .doesNotContain(email).doesNotContain("Bearer"));
        }
        // ADR-064: queries ONLY. Connection and ResultSet observations cost about a fifth of the CPU
        // under load and nothing reads them (acquire time comes from Hikari's own metrics).
        assertThat(meters.find("jdbc.query").timers()).as("query timer kept").isNotEmpty();
        assertThat(meters.find("jdbc.connection").meters()).as("no connection observation").isEmpty();
        assertThat(meters.find("jdbc.result-set").meters()).as("no result-set observation").isEmpty();
        assertThat(SPANS).as("no connection / result-set spans").noneMatch(s -> s.getKind() == SpanKind.CLIENT
                && ("connection".equals(s.getName()) || "result-set".equals(s.getName())));
        List<String> traces = SPANS.stream().filter(s -> issueEvents.contains(s.getAttributes().get(
                AttributeKey.stringKey("nexus.event_id")))).map(SpanData::getTraceId).distinct().toList();
        assertThat(traces).as("two requests, two traces").hasSize(2);
        assertThat(meters.find("nexus.event.delivery").tag("event.type", "IssueCreated").tag("transport", "outbox")
                .timer()).isNotNull().satisfies(t -> assertThat(t.count()).isGreaterThanOrEqualTo(2));
        assertThat(MDC.get("event_id")).isNull();
    }

    private SpanData awaitSpan(java.util.function.Predicate<SpanData> match) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            tracerProvider.forceFlush().join(5, TimeUnit.SECONDS);
            for (SpanData s : SPANS) {
                if (match.test(s)) {
                    return s;
                }
            }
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
