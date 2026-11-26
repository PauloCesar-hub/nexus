package com.nexus.api.ai.infrastructure.ollama;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nexus.api.ai.application.service.AiUnavailableException;
import com.nexus.api.ai.application.service.ChatMessage;
import com.nexus.api.ai.application.service.ChatRequest;
import com.nexus.api.ai.application.service.ChatResult;
import com.nexus.api.ai.application.service.ToolCall;
import com.nexus.api.ai.application.service.ToolDefinition;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Wire format and every failure mode of the Ollama adapter, against a local stub (ADR-049). */
class OllamaChatModelTest {

    private static final String SECRET_PROMPT = "tenant-secret-7f3a";

    private HttpServer server;
    private final AtomicReference<String> lastPath = new AtomicReference<>();
    private final AtomicReference<String> lastBody = new AtomicReference<>();

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop(0);
        }
    }

    private URI stub(int status, String body, long delayMillis) throws IOException {
        return stub(status, body.getBytes(StandardCharsets.UTF_8), delayMillis);
    }

    private URI stub(int status, byte[] body, long delayMillis) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            lastPath.set(exchange.getRequestURI().getPath());
            lastBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            try {
                Thread.sleep(delayMillis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort());
    }

    private static OllamaChatModel model(URI base, int maxBytes) {
        return new OllamaChatModel(base, "test-model", Duration.ofSeconds(1), Duration.ofMillis(800), maxBytes);
    }

    private static ChatRequest request() {
        return new ChatRequest(List.of(ChatMessage.system("You are terse."), ChatMessage.user(SECRET_PROMPT)),
                List.of(new ToolDefinition("get_issue", "Get an issue by key",
                        Map.of("type", "object", "properties", Map.of("key", Map.of("type", "string"))))),
                64);
    }

    @Test
    void sendsANonStreamingChatWithToolsAndParsesText() throws IOException {
        URI base = stub(200, """
                {"model":"test-model","message":{"role":"assistant","content":"Hello."},
                 "prompt_eval_count":12,"eval_count":3,"done":true}""", 0);

        ChatResult result = model(base, 4096).chat(request());

        assertThat(lastPath.get()).isEqualTo("/api/chat");
        JsonNode sent = JsonMapper.builder().build().readTree(lastBody.get());
        assertThat(sent.path("model").asString()).isEqualTo("test-model");
        assertThat(sent.path("stream").asBoolean(true)).isFalse();
        assertThat(sent.path("messages").get(0).path("role").asString()).isEqualTo("system");
        assertThat(sent.path("messages").get(1).path("role").asString()).isEqualTo("user");
        assertThat(sent.path("messages").get(1).path("content").asString()).isEqualTo(SECRET_PROMPT);
        assertThat(sent.path("tools").get(0).path("type").asString()).isEqualTo("function");
        assertThat(sent.path("tools").get(0).path("function").path("name").asString()).isEqualTo("get_issue");
        assertThat(sent.path("options").path("num_predict").asInt()).isEqualTo(64);

        assertThat(result.message().content()).isEqualTo("Hello.");
        assertThat(result.wantsTools()).isFalse();
        assertThat(result.model()).isEqualTo("test-model");
        assertThat(result.usage()).isEqualTo(new ChatResult.Usage(12, 3));
    }

    @Test
    void parsesToolCalls() throws IOException {
        URI base = stub(200, """
                {"model":"test-model","message":{"role":"assistant","content":"",
                 "tool_calls":[{"function":{"name":"get_issue","arguments":{"key":"NEX-1"}}}]}}""", 0);

        ChatResult result = model(base, 4096).chat(request());

        assertThat(result.wantsTools()).isTrue();
        assertThat(result.message().toolCalls()).containsExactly(new ToolCall("get_issue", Map.of("key", "NEX-1")));
    }

    @Test
    void sendsToolResultsBackWithTheToolName() throws IOException {
        URI base = stub(200, "{\"message\":{\"role\":\"assistant\",\"content\":\"ok\"}}", 0);
        ChatMessage call = new ChatMessage(ChatMessage.Role.ASSISTANT, "",
                List.of(new ToolCall("get_issue", Map.of("key", "NEX-1"))), null);

        model(base, 4096).chat(new ChatRequest(
                List.of(ChatMessage.user("q"), call, ChatMessage.tool("get_issue", "{\"title\":\"t\"}")), List.of(), 8));

        JsonNode messages = JsonMapper.builder().build().readTree(lastBody.get()).path("messages");
        assertThat(messages.get(1).path("tool_calls").get(0).path("function").path("arguments").path("key")
                .asString()).isEqualTo("NEX-1");
        assertThat(messages.get(2).path("role").asString()).isEqualTo("tool");
        assertThat(messages.get(2).path("tool_name").asString()).isEqualTo("get_issue");
        assertThat(JsonMapper.builder().build().readTree(lastBody.get()).has("tools")).isFalse();
    }

    @Test
    void anErrorStatusNeverCarriesTheProvidersBody() throws IOException {
        URI base = stub(500, "{\"error\":\"model failed on: " + SECRET_PROMPT + "\"}", 0);

        assertThatThrownBy(() -> model(base, 4096).chat(request()))
                .isInstanceOfSatisfying(AiUnavailableException.class, e -> {
                    assertThat(e.reason()).isEqualTo("http_status");
                    assertThat(e.getMessage()).doesNotContain(SECRET_PROMPT);
                    assertThat(e.getCause()).isNull();
                });
    }

    @Test
    void aReplyOverTheCapIsRefused() throws IOException {
        byte[] huge = new byte[10_000];
        java.util.Arrays.fill(huge, (byte) ' ');
        URI base = stub(200, huge, 0);

        assertThatThrownBy(() -> model(base, 4096).chat(request()))
                .isInstanceOfSatisfying(AiUnavailableException.class,
                        e -> assertThat(e.reason()).isEqualTo("too_large"));
    }

    @Test
    void aReplyExactlyAtTheCapIsRead() throws IOException {
        String body = "{\"message\":{\"role\":\"assistant\",\"content\":\"x\"}}";
        URI base = stub(200, body, 0);

        assertThat(model(base, body.length()).chat(request()).message().content()).isEqualTo("x");
    }

    @Test
    void aSlowProviderTimesOut() throws IOException {
        URI base = stub(200, "{\"message\":{\"content\":\"late\"}}", 3_000);

        assertThatThrownBy(() -> model(base, 4096).chat(request()))
                .isInstanceOfSatisfying(AiUnavailableException.class,
                        e -> assertThat(e.reason()).isEqualTo("timeout"));
    }

    /** Headers at once, then the body forever: {@code slowly} = a byte every 100 ms, else 8 KB chunks flat out. */
    private URI endless(boolean slowly) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            exchange.getRequestBody().readAllBytes();
            exchange.sendResponseHeaders(200, 0);
            try (var out = exchange.getResponseBody()) {
                byte[] chunk = new byte[slowly ? 1 : 8192];
                java.util.Arrays.fill(chunk, (byte) ' ');
                for (int i = 0; i < 100_000; i++) {
                    out.write(chunk);
                    out.flush();
                    if (slowly) {
                        Thread.sleep(100);
                    }
                }
            } catch (IOException | InterruptedException clientGone) {
                // expected: the adapter cancels
            }
        });
        server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool());
        server.start();
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort());
    }

    @Test
    void aBodyTrickledAfterTheHeadersStillHitsTheDeadline() throws IOException {
        URI base = endless(true);
        long started = System.nanoTime();

        assertThatThrownBy(() -> model(base, 1_000_000).chat(request()))
                .isInstanceOfSatisfying(AiUnavailableException.class,
                        e -> assertThat(e.reason()).isEqualTo("timeout"));
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(5));
    }

    @Test
    void anEndlessBodyStopsAtTheCap() throws IOException {
        URI base = endless(false);

        assertThatThrownBy(() -> model(base, 64 * 1024).chat(request()))
                .isInstanceOfSatisfying(AiUnavailableException.class,
                        e -> assertThat(e.reason()).isEqualTo("too_large"));
    }

    @Test
    void aDeadProviderIsAConnectionFailure() throws IOException {
        int port;
        try (ServerSocket free = new ServerSocket(0)) {
            port = free.getLocalPort();
        }

        assertThatThrownBy(() -> model(URI.create("http://127.0.0.1:" + port), 4096).chat(request()))
                .isInstanceOfSatisfying(AiUnavailableException.class,
                        e -> assertThat(e.reason()).isEqualTo("connection"));
    }

    @Test
    void garbageIsUnreadableWithoutEchoingIt() throws IOException {
        URI base = stub(200, "not json " + SECRET_PROMPT, 0);

        assertThatThrownBy(() -> model(base, 4096).chat(request()))
                .isInstanceOfSatisfying(AiUnavailableException.class, e -> {
                    assertThat(e.reason()).isEqualTo("unreadable");
                    assertThat(e.getMessage()).doesNotContain(SECRET_PROMPT);
                    assertThat(e.getCause()).isNull();
                });
    }

    @Test
    void aReplyWithoutAMessageIsUnreadable() throws IOException {
        URI base = stub(200, "{\"done\":true}", 0);

        assertThatThrownBy(() -> model(base, 4096).chat(request()))
                .isInstanceOfSatisfying(AiUnavailableException.class,
                        e -> assertThat(e.reason()).isEqualTo("unreadable"));
    }

    @Test
    void theBaseUrlPathIsIgnoredTheEndpointIsFixed() throws IOException {
        URI base = stub(200, "{\"message\":{\"content\":\"ok\"}}", 0);

        model(URI.create(base + "/somewhere/else"), 4096).chat(request());

        assertThat(lastPath.get()).isEqualTo("/api/chat");
    }
}
