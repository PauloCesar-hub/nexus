package com.nexus.api.realtime;

import static org.assertj.core.api.Assertions.assertThat;

import com.nexus.api.NexusApplication;
import com.nexus.api.shared.infrastructure.outbox.OutboxRelay;
import com.nexus.api.support.AbstractPostgresIntegrationTest;
import java.lang.reflect.Type;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.messaging.converter.JacksonJsonMessageConverter;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;
import org.testcontainers.containers.GenericContainer;
import tools.jackson.databind.ObjectMapper;

/**
 * ROADMAP 6.2 / ADR-032: two API instances share one database and one Redis.
 * A client connected to instance B receives an event produced (and relayed)
 * on instance A.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class MultiInstanceRealtimeIntegrationTest extends AbstractPostgresIntegrationTest {

    @SuppressWarnings("resource")
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    static {
        REDIS.start();
    }

    @DynamicPropertySource
    static void fanout(DynamicPropertyRegistry registry) {
        registry.add("nexus.realtime.fanout", () -> "redis");
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
    }

    private static ConfigurableApplicationContext instanceB;
    private static int portB;

    @BeforeAll
    static void startSecondInstance() {
        Map<String, Object> props = new HashMap<>(infrastructureProperties());
        props.put("server.port", 0);
        props.put("nexus.runtime.roles", "api");                 // B only serves sockets and HTTP
        props.put("nexus.realtime.fanout", "redis");
        props.put("spring.data.redis.host", REDIS.getHost());
        props.put("spring.data.redis.port", REDIS.getMappedPort(6379));
        // As COMMAND-LINE arguments: builder.properties(...) are DEFAULT properties (lowest
        // precedence) - application.yml silently won and B ran on 8080 against the dev database.
        String[] args = props.entrySet().stream().map(e -> "--" + e.getKey() + "=" + e.getValue())
                .toArray(String[]::new);
        instanceB = new SpringApplicationBuilder(NexusApplication.class).run(args);
        portB = Integer.parseInt(instanceB.getEnvironment().getProperty("local.server.port"));
        // Guard: B must never touch a developer's database. An earlier version of this test
        // passed B's settings with the wrong precedence and B migrated the local dev DB.
        assertThat(instanceB.getEnvironment().getProperty("spring.datasource.url"))
                .isEqualTo(infrastructureProperties().get("spring.datasource.url"));
        assertThat(instanceB.getEnvironment().getProperty("nexus.runtime.roles")).isEqualTo("api");
    }

    @AfterAll
    static void stopSecondInstance() {
        if (instanceB != null) {
            instanceB.close();
        }
    }

    @LocalServerPort
    private int portA;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private OutboxRelay relayA;

    private final HttpClient http = HttpClient.newHttpClient();

    /**
     * ROADMAP 13.2 / ADR-064: by default a listener container starts a NEW platform thread per
     * message (the load test counted 87,675). Both containers must dispatch on their bounded
     * one-thread executor.
     */
    @Test
    void pubSubListenersDispatchOnTheirBoundedExecutorNeverAThreadPerMessage() {
        Map<String, String> executorOf = Map.of(
                "realtimeFanout", "realtimeFanoutExecutor",
                "cacheInvalidationListener", "cacheInvalidationExecutor");
        executorOf.forEach((container, executor) -> assertThat(
                ReflectionTestUtils.getField(instanceB.getBean(container), "taskExecutor"))
                .as(container).isSameAs(instanceB.getBean(executor)));
    }

    @Test
    void aClientOnInstanceBReceivesAnEventProducedOnInstanceA() throws Exception {
        relayA.drainAll();
        String owner = token("own-" + UUID.randomUUID() + "@example.com");
        String org = id(send("POST", "/organizations", Map.of("name", "M", "slug", "m-" + suffix()), owner));
        String project = id(send("POST", "/projects", Map.of("organizationId", org, "name", "P", "key", "MIX",
                "visibility", "ORGANIZATION"), owner));

        WebSocketStompClient stomp = new WebSocketStompClient(new StandardWebSocketClient());
        stomp.setMessageConverter(new JacksonJsonMessageConverter());
        try {
            StompHeaders connect = new StompHeaders();
            connect.add("Authorization", "Bearer " + owner);
            StompSession onB = stomp.connectAsync("ws://localhost:" + portB + "/ws", new WebSocketHttpHeaders(),
                    connect, new StompSessionHandlerAdapter() { }).get(5, TimeUnit.SECONDS);
            BlockingQueue<Map<String, Object>> inbox = new LinkedBlockingQueue<>();
            onB.subscribe("/topic/projects/" + project, new StompFrameHandler() {
                @Override
                public Type getPayloadType(StompHeaders headers) {
                    return Map.class;
                }

                @Override
                @SuppressWarnings("unchecked")
                public void handleFrame(StompHeaders headers, Object payload) {
                    inbox.add((Map<String, Object>) payload);
                }
            });
            Thread.sleep(300);   // let the SUBSCRIBE reach B

            String issue = id(send("POST", "/issues", Map.of("projectId", project, "title", "t"), owner));   // on A
            relayA.drainAll();                                                                                   // A relays

            Map<String, Object> received = inbox.poll(10, TimeUnit.SECONDS);
            assertThat(received).as("event from instance A delivered by instance B").isNotNull()
                    .containsEntry("type", "IssueCreated").containsEntry("issueId", issue);
        } finally {
            stomp.stop();
        }
    }

    /** ADR-033: a write on A evicts B's cached project facts through Redis - no 30 s stale window on B. */
    @Test
    void aVisibilityChangeOnAIsEnforcedOnBRightAway() throws Exception {
        String owner = token("own-" + UUID.randomUUID() + "@example.com");
        String memberEmail = "mem-" + UUID.randomUUID() + "@example.com";
        String member = token(memberEmail);
        String org = id(send("POST", "/organizations", Map.of("name", "C", "slug", "c-" + suffix()), owner));
        assertThat(send("POST", "/organizations/" + org + "/members", Map.of("email", memberEmail, "role", "MEMBER"),
                owner).statusCode()).isEqualTo(201);
        String project = id(send("POST", "/projects", Map.of("organizationId", org, "name", "P", "key", "INV",
                "visibility", "ORGANIZATION"), owner));
        String issue = id(send("POST", "/issues", Map.of("projectId", project, "title", "t"), owner));
        assertThat(sendTo(portB, "GET", "/issues/" + issue, null, member).statusCode()).isEqualTo(200);   // B warm
        assertThat(sendTo(portB, "GET", "/issues/" + issue, null, member).statusCode()).isEqualTo(200);

        assertThat(send("PATCH", "/projects/" + project + "/visibility", Map.of("visibility", "PRIVATE"), owner)
                .statusCode()).isEqualTo(200);                                                            // on A

        int status = 200;
        for (int i = 0; i < 20 && status == 200; i++) {
            Thread.sleep(100);
            status = sendTo(portB, "GET", "/issues/" + issue, null, member).statusCode();
        }
        assertThat(status).as("B denied within 2 s, not after its 30 s TTL").isEqualTo(404);
    }

    // --- helpers (all HTTP goes to instance A)

    private String token(String email) throws Exception {
        send("POST", "/auth/register", Map.of("email", email, "password", "s3cret1234", "displayName", "M"), null);
        return objectMapper.readTree(send("POST", "/auth/login", Map.of("email", email, "password", "s3cret1234"), null)
                .body()).get("accessToken").asString();
    }

    private HttpResponse<String> send(String method, String path, Object body, String token) throws Exception {
        return sendTo(portA, method, path, body, token);
    }

    private HttpResponse<String> sendTo(int port, String method, String path, Object body, String token)
            throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "application/json")
                .method(method, HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)));
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private String id(HttpResponse<String> r) {
        assertThat(r.statusCode()).as(r.body()).isBetween(200, 299);
        return objectMapper.readTree(r.body()).get("id").asString();
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
