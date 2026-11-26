package com.nexus.api.ai.infrastructure.ollama;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nexus.api.ai.application.service.AiUnavailableException;
import com.nexus.api.ai.application.service.EmbeddingModel.Purpose;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Wire format and failure modes of the embedding adapter, against a local stub (ADR-054). */
class OllamaEmbeddingModelTest {

    private static final String SECRET = "tenant-secret-9b1c";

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
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            lastPath.set(exchange.getRequestURI().getPath());
            lastBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            try {
                Thread.sleep(delayMillis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort());
    }

    private static OllamaEmbeddingModel model(URI base, int maxBytes, int maxChars) {
        return new OllamaEmbeddingModel(base, "embed-model", Duration.ofSeconds(1), Duration.ofMillis(800), maxBytes,
                maxChars, "search_document: ", "search_query: ");
    }

    @Test
    void sendsOneInputWithThePurposePrefixAndParsesTheVector() throws IOException {
        URI base = stub(200, "{\"model\":\"embed-model\",\"embeddings\":[[0.5,-0.25,1e-3]]}", 0);

        float[] vector = model(base, 1 << 20, 8000).embed("checkout fails", Purpose.QUERY);

        assertThat(vector).containsExactly(0.5f, -0.25f, 0.001f);
        assertThat(lastPath.get()).isEqualTo("/api/embed");
        JsonNode sent = JsonMapper.builder().build().readTree(lastBody.get());
        assertThat(sent.get("model").asString()).isEqualTo("embed-model");
        assertThat(sent.get("input").asString()).isEqualTo("search_query: checkout fails");
        assertThat(sent.get("truncate").asBoolean()).isTrue();

        model(base, 1 << 20, 8000).embed("checkout fails", Purpose.DOCUMENT);
        assertThat(lastBody.get()).contains("search_document: checkout fails");
    }

    @Test
    void longTextIsCutBeforeItLeavesWithoutSplittingASurrogatePair() {
        OllamaEmbeddingModel model = model(URI.create("http://127.0.0.1:1"), 1 << 20, 20);
        String input = (String) model.payload("x".repeat(1) + "😀".repeat(20), Purpose.DOCUMENT).get("input");

        assertThat(input.length()).isLessThanOrEqualTo(20);
        assertThat(Character.isHighSurrogate(input.charAt(input.length() - 1))).isFalse();
        assertThat(input).startsWith("search_document: x");
    }

    @Test
    void badRepliesAreUnreadableAndNeverEchoTheBody() throws IOException {
        for (String body : new String[] {
                "{\"embeddings\":[]}",
                "{\"embeddings\":[[]]}",
                "{\"embeddings\":[[1,2],[3,4]]}",
                "{\"embeddings\":[[\"a\"]]}",
                "{\"embeddings\":[[1e60]]}",
                "{\"nothing\":true}",
                "not json " + SECRET}) {
            URI base = stub(200, body, 0);
            assertThatThrownBy(() -> model(base, 1 << 20, 8000).embed(SECRET, Purpose.DOCUMENT))
                    .isInstanceOf(AiUnavailableException.class)
                    .hasMessageNotContaining(SECRET)
                    .satisfies(e -> assertThat(((AiUnavailableException) e).reason()).isEqualTo("unreadable"));
            stop();
        }
    }

    @Test
    void tooManyDimensionsAreRefused() throws IOException {
        StringBuilder sb = new StringBuilder("{\"embeddings\":[[");
        for (int i = 0; i <= OllamaEmbeddingModel.MAX_DIMENSIONS; i++) {
            sb.append(i == 0 ? "" : ",").append("0.1");
        }
        URI base = stub(200, sb.append("]]}").toString(), 0);

        assertThatThrownBy(() -> model(base, 1 << 20, 8000).embed("t", Purpose.DOCUMENT))
                .isInstanceOf(AiUnavailableException.class);
    }

    @Test
    void errorStatusTooLargeAndSlowRepliesAreUnavailable() throws IOException {
        URI error = stub(500, "{\"error\":\"model 'x' not found: " + SECRET + "\"}", 0);
        assertThatThrownBy(() -> model(error, 1 << 20, 8000).embed("t", Purpose.DOCUMENT))
                .isInstanceOf(AiUnavailableException.class).hasMessageNotContaining(SECRET)
                .satisfies(e -> assertThat(((AiUnavailableException) e).reason()).isEqualTo("http_status"));
        stop();

        URI large = stub(200, "{\"embeddings\":[[" + "0.1,".repeat(2000) + "0.1]]}", 0);
        assertThatThrownBy(() -> model(large, 1000, 8000).embed("t", Purpose.DOCUMENT))
                .satisfies(e -> assertThat(((AiUnavailableException) e).reason()).isEqualTo("too_large"));
        stop();

        URI slow = stub(200, "{\"embeddings\":[[0.1]]}", 3000);
        long started = System.nanoTime();
        assertThatThrownBy(() -> model(slow, 1 << 20, 8000).embed("t", Purpose.DOCUMENT))
                .satisfies(e -> assertThat(((AiUnavailableException) e).reason()).isEqualTo("timeout"));
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(2));
    }

    @Test
    void anUnreachableProviderIsAConnectionFailure() {
        assertThatThrownBy(() -> model(URI.create("http://127.0.0.1:1"), 1 << 20, 8000).embed("t", Purpose.QUERY))
                .satisfies(e -> assertThat(((AiUnavailableException) e).reason()).isEqualTo("connection"));
    }
}
