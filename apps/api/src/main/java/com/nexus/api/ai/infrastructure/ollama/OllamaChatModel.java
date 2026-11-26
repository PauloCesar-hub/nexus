package com.nexus.api.ai.infrastructure.ollama;

import com.nexus.api.ai.application.service.AiUnavailableException;
import com.nexus.api.ai.application.service.ChatMessage;
import com.nexus.api.ai.application.service.ChatModel;
import com.nexus.api.ai.application.service.ChatRequest;
import com.nexus.api.ai.application.service.ChatResult;
import com.nexus.api.ai.application.service.ToolCall;
import com.nexus.api.ai.application.service.ToolDefinition;
import com.nexus.api.shared.infrastructure.http.CappedBodySubscriber;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@link ChatModel} over Ollama's {@code POST /api/chat} (ROADMAP 10.1, ADR-049),
 * non-streaming, with tool calling.
 *
 * <ul>
 *   <li>The base URL comes from configuration only - never from a request (SSRF).</li>
 *   <li>Bounded: a connect timeout and ONE deadline for the whole exchange, body included;
 *       the reply is read through a byte cap that cancels the stream when exceeded.</li>
 *   <li>Nothing about the conversation is logged; failures carry a fixed reason
 *       code, never Ollama's error body (it can echo the prompt).</li>
 * </ul>
 */
public final class OllamaChatModel implements ChatModel {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final HttpClient http;
    private final URI chatUri;
    private final String model;
    private final Duration requestTimeout;
    private final int maxResponseBytes;

    public OllamaChatModel(URI baseUrl, String model, Duration connectTimeout, Duration requestTimeout,
                           int maxResponseBytes) {
        this.http = HttpClient.newBuilder().connectTimeout(connectTimeout).build();
        this.chatUri = baseUrl.resolve("/api/chat");
        this.model = model;
        this.requestTimeout = requestTimeout;
        this.maxResponseBytes = maxResponseBytes;
    }

    @Override
    public String provider() {
        return "ollama";
    }

    @Override
    public ChatResult chat(ChatRequest request) {
        long started = System.nanoTime();
        byte[] body = JSON.writeValueAsBytes(payload(request));
        HttpRequest httpRequest = HttpRequest.newBuilder(chatUri)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(body))
                .build();
        // HttpRequest.timeout bounds only the wait for the headers: a provider that then
        // trickles the body would hold this thread forever. ONE deadline for the whole
        // exchange, body included; on expiry the exchange is cancelled.
        CompletableFuture<HttpResponse<byte[]>> exchange =
                http.sendAsync(httpRequest, info -> new CappedBodySubscriber(maxResponseBytes));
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
        byte[] reply = response.body();
        if (response.statusCode() != 200) {
            throw new AiUnavailableException("http_status", null);   // body NOT included: may echo the prompt
        }
        try {
            return parse(JSON.readTree(reply), Duration.ofNanos(System.nanoTime() - started));
        } catch (JacksonException | IllegalArgumentException | NullPointerException unreadable) {
            throw new AiUnavailableException("unreadable", null);
        }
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
        return new AiUnavailableException("connection", null);   // causes are dropped: none may carry content
    }

    Map<String, Object> payload(ChatRequest request) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("model", model);
        payload.put("stream", false);
        List<Map<String, Object>> messages = new ArrayList<>();
        for (ChatMessage m : request.messages()) {
            Map<String, Object> message = new LinkedHashMap<>();
            message.put("role", m.role().name().toLowerCase(Locale.ROOT));
            message.put("content", m.content());
            if (!m.toolCalls().isEmpty()) {
                message.put("tool_calls", m.toolCalls().stream()
                        .map(c -> Map.of("function", Map.of("name", c.name(), "arguments", c.arguments())))
                        .toList());
            }
            if (m.toolName() != null) {
                message.put("tool_name", m.toolName());
            }
            messages.add(message);
        }
        payload.put("messages", messages);
        if (!request.tools().isEmpty()) {
            List<Map<String, Object>> tools = new ArrayList<>();
            for (ToolDefinition t : request.tools()) {
                tools.add(Map.of("type", "function", "function",
                        Map.of("name", t.name(), "description", t.description(), "parameters", t.parameters())));
            }
            payload.put("tools", tools);
        }
        payload.put("options", Map.of("num_predict", request.maxTokens(), "temperature", 0));
        return payload;
    }

    private ChatResult parse(JsonNode root, Duration latency) {
        JsonNode message = root.required("message");
        List<ToolCall> calls = new ArrayList<>();
        JsonNode toolCalls = message.path("tool_calls");
        if (toolCalls.isArray()) {
            for (JsonNode call : toolCalls) {
                JsonNode function = call.required("function");
                JsonNode arguments = function.path("arguments");
                @SuppressWarnings("unchecked")
                Map<String, Object> args = arguments.isObject()
                        ? JSON.convertValue(arguments, Map.class) : Map.of();
                calls.add(new ToolCall(function.required("name").asString(), args));
            }
        }
        ChatMessage reply = new ChatMessage(ChatMessage.Role.ASSISTANT, message.path("content").asString(""), calls,
                null);
        return new ChatResult(reply, root.path("model").asString(model),
                new ChatResult.Usage(root.path("prompt_eval_count").asLong(0), root.path("eval_count").asLong(0)),
                latency);
    }
}
