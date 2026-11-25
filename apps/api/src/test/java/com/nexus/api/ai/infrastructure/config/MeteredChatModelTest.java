package com.nexus.api.ai.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nexus.api.ai.application.service.AiUnavailableException;
import com.nexus.api.ai.application.service.ChatMessage;
import com.nexus.api.ai.application.service.ChatModel;
import com.nexus.api.ai.application.service.ChatRequest;
import com.nexus.api.ai.application.service.ChatResult;
import com.nexus.api.ai.application.service.ToolCall;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class MeteredChatModelTest {

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final ChatRequest request = new ChatRequest(List.of(ChatMessage.user("secret question")), List.of(), 8);

    private static ChatModel replying(ChatMessage message) {
        return new ChatModel() {
            @Override
            public ChatResult chat(ChatRequest r) {
                return new ChatResult(message, "m", new ChatResult.Usage(10, 4), Duration.ZERO);
            }

            @Override
            public String provider() {
                return "ollama";
            }
        };
    }

    @Test
    void countsTokensAndTimesTheOutcome() {
        new MeteredChatModel(replying(new ChatMessage(ChatMessage.Role.ASSISTANT, "a", List.of(), null)), "m", meters)
                .chat(request);

        assertThat(meters.get("nexus.ai.requests").tags("provider", "ollama", "model", "m", "outcome", "text")
                .timer().count()).isEqualTo(1);
        assertThat(meters.get("nexus.ai.tokens").tags("kind", "prompt").counter().count()).isEqualTo(10);
        assertThat(meters.get("nexus.ai.tokens").tags("kind", "completion").counter().count()).isEqualTo(4);
    }

    @Test
    void aToolCallIsItsOwnOutcome() {
        new MeteredChatModel(replying(new ChatMessage(ChatMessage.Role.ASSISTANT, "",
                List.of(new ToolCall("get_issue", Map.of())), null)), "m", meters).chat(request);

        assertThat(meters.get("nexus.ai.requests").tag("outcome", "tool_calls").timer().count()).isEqualTo(1);
    }

    @Test
    void aFailureIsTimedWithItsReasonAndRethrown() {
        ChatModel failing = new ChatModel() {
            @Override
            public ChatResult chat(ChatRequest r) {
                throw new AiUnavailableException("timeout", null);
            }

            @Override
            public String provider() {
                return "ollama";
            }
        };

        assertThatThrownBy(() -> new MeteredChatModel(failing, "m", meters).chat(request))
                .isInstanceOf(AiUnavailableException.class);
        assertThat(meters.get("nexus.ai.requests").tag("outcome", "timeout").timer().count()).isEqualTo(1);
        assertThat(meters.find("nexus.ai.tokens").meters()).isEmpty();
    }

    @Test
    void noMeterCarriesConversationContent() {
        new MeteredChatModel(replying(new ChatMessage(ChatMessage.Role.ASSISTANT, "answer", List.of(), null)), "m",
                meters).chat(request);

        for (Meter meter : meters.getMeters()) {
            assertThat(meter.getId().toString()).doesNotContain("secret question").doesNotContain("answer");
        }
    }
}
