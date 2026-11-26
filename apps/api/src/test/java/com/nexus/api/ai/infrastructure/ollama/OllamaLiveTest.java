package com.nexus.api.ai.infrastructure.ollama;

import static org.assertj.core.api.Assertions.assertThat;

import com.nexus.api.ai.application.service.ChatMessage;
import com.nexus.api.ai.application.service.ChatRequest;
import com.nexus.api.ai.application.service.ChatResult;
import com.nexus.api.ai.application.service.ToolDefinition;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/**
 * Against a real Ollama (opt-in: {@code NEXUS_AI_LIVE=true}, model from
 * {@code NEXUS_AI_LIVE_MODEL}, default qwen2.5:0.5b). Not in CI: a model's answer is not
 * deterministic, so only the protocol round trip is asserted, never the wording.
 */
@EnabledIfEnvironmentVariable(named = "NEXUS_AI_LIVE", matches = "true")
class OllamaLiveTest {

    private final String modelName = System.getenv().getOrDefault("NEXUS_AI_LIVE_MODEL", "qwen2.5:0.5b");
    private final OllamaChatModel model = new OllamaChatModel(URI.create("http://127.0.0.1:11434"), modelName,
            Duration.ofSeconds(2), Duration.ofSeconds(120), 1_048_576);

    @Test
    void answersAPlainQuestion() {
        ChatResult result = model.chat(new ChatRequest(List.of(ChatMessage.user("Reply with the word: pong")),
                List.of(), 16));

        assertThat(result.message().content()).isNotBlank();
        assertThat(result.usage().promptTokens()).isPositive();
        assertThat(result.usage().completionTokens()).isPositive();
    }

    @Test
    void roundTripsAToolCall() {
        ToolDefinition getIssue = new ToolDefinition("get_issue", "Look up an issue by its key, e.g. NEX-12",
                Map.of("type", "object", "properties", Map.of("key", Map.of("type", "string")),
                        "required", List.of("key")));
        List<ChatMessage> messages = new ArrayList<>(List.of(
                ChatMessage.system("Use the tools to answer."),
                ChatMessage.user("What is the title of issue NEX-12?")));

        ChatResult first = model.chat(new ChatRequest(messages, List.of(getIssue), 128));
        assertThat(first.wantsTools()).as("model asked for a tool").isTrue();
        assertThat(first.message().toolCalls().getFirst().name()).isEqualTo("get_issue");

        messages.add(first.message());
        messages.add(ChatMessage.tool("get_issue", "{\"key\":\"NEX-12\",\"title\":\"Login page is slow\"}"));
        ChatResult second = model.chat(new ChatRequest(messages, List.of(getIssue), 128));

        assertThat(second.message().content()).isNotBlank();
    }
}
