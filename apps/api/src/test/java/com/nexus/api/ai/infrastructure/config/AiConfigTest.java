package com.nexus.api.ai.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nexus.api.ai.application.service.AiDisabledException;
import com.nexus.api.ai.application.service.ChatMessage;
import com.nexus.api.ai.application.service.ChatModel;
import com.nexus.api.ai.application.service.ChatRequest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

class AiConfigTest {

    private ChatModel build(String provider) {
        return new AiConfig().chatModel(provider, URI.create("http://127.0.0.1:1"), "m", Duration.ofSeconds(1),
                Duration.ofSeconds(1), 1024, new SimpleMeterRegistry());
    }

    @Test
    void offByDefaultAndRefusesEveryCall() {
        ChatModel none = build("none");

        assertThat(none.provider()).isEqualTo("none");
        assertThatThrownBy(() -> none.chat(new ChatRequest(List.of(ChatMessage.user("q")), List.of(), 8)))
                .isInstanceOf(AiDisabledException.class);
    }

    @Test
    void ollamaIsMetered() {
        ChatModel ollama = build("ollama");

        assertThat(ollama).isInstanceOf(MeteredChatModel.class);
        assertThat(ollama.provider()).isEqualTo("ollama");
    }

    @Test
    void anUnknownProviderFailsStartup() {
        assertThatThrownBy(() -> build("openai")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> build("Ollama")).isInstanceOf(IllegalStateException.class);
    }
}
