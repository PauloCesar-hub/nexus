package com.nexus.api.realtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nexus.api.shared.infrastructure.outbox.OutboxRelay;
import com.nexus.api.support.AbstractPostgresIntegrationTest;
import com.nexus.api.support.HttpApi;
import java.lang.reflect.Type;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.messaging.converter.JacksonJsonMessageConverter;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;
import tools.jackson.databind.ObjectMapper;

/** ROADMAP 6.1 / ADR-031: the STOMP gateway against the real server. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class RealtimeGatewayIntegrationTest extends AbstractPostgresIntegrationTest {

    record User(String token, UUID id, String email) {
    }

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private OutboxRelay relay;

    private final HttpClient http = HttpClient.newHttpClient();
    private WebSocketStompClient stomp;
    private HttpApi api;
    private User owner;
    private User member;
    private String org;

    @BeforeEach
    void setUp() throws Exception {
        relay.drainAll();
        stomp = new WebSocketStompClient(new StandardWebSocketClient());
        stomp.setMessageConverter(new JacksonJsonMessageConverter());
        api = new HttpApi(objectMapper, port);
        owner = user("own");
        member = user("mem");
        org = id(send("POST", "/organizations", Map.of("name", "R", "slug", "r-" + suffix()), owner));
        ok(send("POST", "/organizations/" + org + "/members", Map.of("email", member.email(), "role", "MEMBER"), owner));
    }

    @AfterEach
    void tearDown() {
        stomp.stop();
    }

    @Test
    void connectingWithoutAValidTokenIsRefused() {
        assertThatThrownBy(() -> connect(null)).isInstanceOf(ExecutionException.class);
        assertThatThrownBy(() -> connect("not.a.token")).isInstanceOf(ExecutionException.class);
    }

    @Test
    void aVisibleProjectsActivityArrivesWithIdsOnly() throws Exception {
        String project = project("RT1", "ORGANIZATION");
        StompSession session = connect(member.token());
        BlockingQueue<Map<String, Object>> inbox = subscribe(session, "/topic/projects/" + project);

        String issue = id(send("POST", "/issues", Map.of("projectId", project, "title", "SECRET-TITLE"), owner));
        relay.drainAll();

        Map<String, Object> message = inbox.poll(5, TimeUnit.SECONDS);
        assertThat(message).isNotNull().containsEntry("type", "IssueCreated").containsEntry("issueId", issue)
                .containsEntry("projectId", project).containsKey("eventId");
        assertThat(message.toString()).doesNotContain("SECRET");
    }

    @Test
    void subscribingToAProjectYouCannotSeeOrToAnUnknownDestinationIsRefused() throws Exception {
        String secret = project("RT2", "PRIVATE");
        StompSession first = connect(member.token());
        BlockingQueue<Map<String, Object>> inbox = subscribe(first, "/topic/projects/" + secret);
        id(send("POST", "/issues", Map.of("projectId", secret, "title", "t"), owner));
        relay.drainAll();
        assertThat(inbox.poll(1, TimeUnit.SECONDS)).isNull();
        awaitDisconnected(first);

        StompSession second = connect(member.token());
        subscribe(second, "/topic/everything");
        awaitDisconnected(second);
    }

    /** A real member of ANOTHER organization, on a project every member of the owner's one can see. */
    @Test
    void anotherOrganizationsMemberIsRefusedAndReceivesNothing() throws Exception {
        String project = project("RT9", "ORGANIZATION");
        User outsider = user("out");
        ok(send("POST", "/organizations", Map.of("name", "O", "slug", "o-" + suffix()), outsider));
        BlockingQueue<Map<String, Object>> ownerInbox = subscribe(connect(owner.token()), "/topic/projects/" + project);
        StompSession session = connect(outsider.token());
        BlockingQueue<Map<String, Object>> inbox = subscribe(session, "/topic/projects/" + project);

        id(send("POST", "/issues", Map.of("projectId", project, "title", "t"), owner));
        relay.drainAll();

        assertThat(ownerInbox.poll(5, TimeUnit.SECONDS)).as("control: the event was pushed").isNotNull();
        assertThat(inbox.poll(1, TimeUnit.SECONDS)).isNull();
        awaitDisconnected(session);
    }

    @Test
    void losingAccessAfterSubscribingStopsTheMessages() throws Exception {
        String project = project("RT3", "ORGANIZATION");
        BlockingQueue<Map<String, Object>> memberInbox = subscribe(connect(member.token()), "/topic/projects/" + project);
        BlockingQueue<Map<String, Object>> ownerInbox = subscribe(connect(owner.token()), "/topic/projects/" + project);

        ok(send("PATCH", "/projects/" + project + "/visibility", Map.of("visibility", "PRIVATE"), owner));
        id(send("POST", "/issues", Map.of("projectId", project, "title", "t"), owner));
        relay.drainAll();

        assertThat(ownerInbox.poll(5, TimeUnit.SECONDS)).as("the owner still sees the project").isNotNull();
        assertThat(memberInbox.poll(1, TimeUnit.SECONDS)).as("the member lost access: nothing").isNull();
    }

    @Test
    void deactivatedSocketStopsReceivingEvents() throws Exception {
        String project = project("OLD", "ORGANIZATION");
        var memberInbox = subscribe(connect(member.token()), "/topic/projects/" + project);
        var ownerInbox = subscribe(connect(owner.token()), "/topic/projects/" + project);
        id(send("POST", "/issues", Map.of("projectId", project, "title", "before"), owner));
        relay.drainAll();
        assertThat(memberInbox.poll(5, TimeUnit.SECONDS)).isNotNull();
        assertThat(ownerInbox.poll(5, TimeUnit.SECONDS)).isNotNull();
        assertThat(send("POST", "/me/deactivate", Map.of("currentPassword", "s3cret1234"), member).statusCode())
                .isEqualTo(204);
        assertThat(send("GET", "/me", null, member).statusCode()).isEqualTo(401);

        String after = id(send("POST", "/issues", Map.of("projectId", project, "title", "after"), owner));
        relay.drainAll();
        assertThat(ownerInbox.poll(5, TimeUnit.SECONDS)).containsEntry("issueId", after);
        var received = memberInbox.poll(2, TimeUnit.SECONDS);
        assertThat(received).isNull();
    }

    @Test
    void notificationsArePushedToTheirRecipientOnly() throws Exception {
        String project = project("RT4", "ORGANIZATION");
        BlockingQueue<Map<String, Object>> memberQueue = subscribe(connect(member.token()), "/user/queue/notifications");
        BlockingQueue<Map<String, Object>> ownerQueue = subscribe(connect(owner.token()), "/user/queue/notifications");

        String issue = id(send("POST", "/issues", Map.of("projectId", project, "title", "t"), owner));
        ok(send("PUT", "/issues/" + issue + "/assignee", Map.of("assigneeId", member.id(), "expectedVersion", 0), owner));
        relay.drainAll();

        Map<String, Object> pushed = memberQueue.poll(5, TimeUnit.SECONDS);
        assertThat(pushed).isNotNull().containsEntry("type", "ISSUE_ASSIGNED").containsEntry("issueId", issue);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notifications WHERE id = ?::uuid AND recipient_id = ?",
                Integer.class, pushed.get("notificationId"), member.id())).isEqualTo(1);
        assertThat(ownerQueue.poll(1, TimeUnit.SECONDS)).isNull();
    }

    @Test
    void clientsCannotSendMessages() throws Exception {
        StompSession session = connect(member.token());
        session.send("/app/anything", Map.of("x", 1));
        awaitDisconnected(session);
    }

    // --- helpers

    private StompSession connect(String token) throws Exception {
        StompHeaders headers = new StompHeaders();
        if (token != null) {
            headers.add("Authorization", "Bearer " + token);
        }
        return stomp.connectAsync("ws://localhost:" + port + "/ws", new WebSocketHttpHeaders(), headers,
                new StompSessionHandlerAdapter() { }).get(5, TimeUnit.SECONDS);
    }

    private static BlockingQueue<Map<String, Object>> subscribe(StompSession session, String destination) {
        BlockingQueue<Map<String, Object>> inbox = new LinkedBlockingQueue<>();
        session.subscribe(destination, new StompFrameHandler() {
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
        return inbox;
    }

    private static void awaitDisconnected(StompSession session) throws InterruptedException {
        for (int i = 0; i < 50 && session.isConnected(); i++) {
            Thread.sleep(100);
        }
        assertThat(session.isConnected()).as("the server closes the session after an ERROR frame").isFalse();
    }

    private String project(String key, String visibility) throws Exception {
        return id(send("POST", "/projects", Map.of("organizationId", org, "name", key, "key", key,
                "visibility", visibility), owner));
    }

    private User user(String name) throws Exception {
        String email = name + "-" + UUID.randomUUID() + "@example.com";
        api.post("/auth/register", Map.of("email", email, "password", "s3cret1234", "displayName", name));
        String token = objectMapper.readTree(api.post("/auth/login", Map.of("email", email, "password", "s3cret1234"))
                .body()).get("accessToken").asString();
        return new User(token, jdbc.queryForObject("SELECT id FROM users WHERE email = ?", UUID.class, email), email);
    }

    private HttpResponse<String> send(String method, String path, Object body, User who) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "application/json").header("Authorization", "Bearer " + who.token())
                .method(method, HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body))).build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private static void ok(HttpResponse<String> r) {
        assertThat(r.statusCode()).as(r.body()).isBetween(200, 299);
    }

    private String id(HttpResponse<String> r) {
        ok(r);
        return objectMapper.readTree(r.body()).get("id").asString();
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
