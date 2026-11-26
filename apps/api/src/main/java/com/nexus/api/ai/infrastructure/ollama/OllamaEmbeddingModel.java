package com.nexus.api.ai.infrastructure.ollama;

import com.nexus.api.ai.application.service.AiUnavailableException;
import com.nexus.api.ai.application.service.EmbeddingModel;
import com.nexus.api.shared.infrastructure.http.CappedBodySubscriber;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@link EmbeddingModel} over Ollama's {@code POST /api/embed} (ROADMAP 10.3, ADR-054). Bounded
 * like {@link OllamaChatModel}: the URL comes from configuration only, ONE deadline for the
 * whole exchange, a byte cap on the reply, fixed failure reasons (never Ollama's body).
 * The input is cut at {@code maxInputChars} before it leaves, and Ollama truncates to the
 * model's context on top ({@code truncate: true}).
 */
public final class OllamaEmbeddingModel implements EmbeddingModel {

    /** Sanity bound on the reply (pgvector stores up to 16000 dimensions; models use 384-3072). */
    static final int MAX_DIMENSIONS = 4096;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final HttpClient http;
    private final URI embedUri;
    private final String model;
    private final Duration requestTimeout;
    private final int maxResponseBytes;
    private final int maxInputChars;
    private final String documentPrefix;
    private final String queryPrefix;

    public OllamaEmbeddingModel(URI baseUrl, String model, Duration connectTimeout, Duration requestTimeout,
                                int maxResponseBytes, int maxInputChars, String documentPrefix,
                                String queryPrefix) {
        this.http = HttpClient.newBuilder().connectTimeout(connectTimeout).build();
        this.embedUri = baseUrl.resolve("/api/embed");
        this.model = model;
        this.requestTimeout = requestTimeout;
        this.maxResponseBytes = maxResponseBytes;
        this.maxInputChars = maxInputChars;
        this.documentPrefix = documentPrefix;
        this.queryPrefix = queryPrefix;
    }

    @Override
    public String model() {
        return model;
    }

    @Override
    public boolean enabled() {
        return true;
    }

    @Override
    public float[] embed(String text, Purpose purpose) {
        byte[] body = JSON.writeValueAsBytes(payload(text, purpose));
        HttpRequest request = HttpRequest.newBuilder(embedUri)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(body))
                .build();
        CompletableFuture<HttpResponse<byte[]>> exchange =
                http.sendAsync(request, info -> new CappedBodySubscriber(maxResponseBytes));
        HttpResponse<byte[]> response;
        try {
            response = exchange.get(requestTimeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException timeout) {
            exchange.cancel(true);
            throw new AiUnavailableException("timeout", null);
        } catch (ExecutionException failed) {
            throw unavailable(failed.getCause());
        } catch (InterruptedException interrupted) {
            exchange.cancel(true);
            Thread.currentThread().interrupt();
            throw new AiUnavailableException("interrupted", null);
        }
        if (response.statusCode() != 200) {
            throw new AiUnavailableException("http_status", null);   // body NOT included: may echo the text
        }
        try {
            return parse(JSON.readTree(response.body()));
        } catch (JacksonException | IllegalArgumentException | NullPointerException unreadable) {
            throw new AiUnavailableException("unreadable", null);
        }
    }

    Map<String, Object> payload(String text, Purpose purpose) {
        String prefixed = (purpose == Purpose.QUERY ? queryPrefix : documentPrefix) + text;
        if (prefixed.length() > maxInputChars) {
            int end = maxInputChars;
            if (Character.isHighSurrogate(prefixed.charAt(end - 1))) {
                end--;   // never send half a surrogate pair
            }
            prefixed = prefixed.substring(0, end);
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("model", model);
        payload.put("input", prefixed);
        payload.put("truncate", true);
        return payload;
    }

    private static float[] parse(JsonNode root) {
        JsonNode embeddings = root.required("embeddings");
        if (!embeddings.isArray() || embeddings.size() != 1) {
            throw new IllegalArgumentException("expected one embedding");
        }
        JsonNode values = embeddings.get(0);
        if (!values.isArray() || values.isEmpty() || values.size() > MAX_DIMENSIONS) {
            throw new IllegalArgumentException("bad dimensions");
        }
        float[] vector = new float[values.size()];
        for (int i = 0; i < vector.length; i++) {
            JsonNode v = values.get(i);
            if (!v.isNumber()) {
                throw new IllegalArgumentException("not a number");
            }
            float f = (float) v.asDouble();
            if (!Float.isFinite(f)) {
                throw new IllegalArgumentException("not finite");
            }
            vector[i] = f;
        }
        return vector;
    }

    private static AiUnavailableException unavailable(Throwable failure) {
        for (Throwable t = failure; t != null; t = t.getCause()) {
            if (t instanceof CappedBodySubscriber.TooLargeException) {
                return new AiUnavailableException("too_large", null);
            }
            if (t instanceof HttpTimeoutException) {
                return new AiUnavailableException("timeout", null);
            }
        }
        return new AiUnavailableException("connection", null);
    }
}
