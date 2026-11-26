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

    // --- retrieval (ADR-054)

    private com.nexus.api.ai.application.service.EmbeddingModel embeddings(String provider, boolean enabled,
                                                                         SimpleMeterRegistry meters) {
        return new AiConfig().embeddingModel(provider, enabled, URI.create("http://127.0.0.1:1"), "e",
                Duration.ofSeconds(1), Duration.ofSeconds(1), 8000, "", "", meters);
    }

    @Test
    void retrievalIsOffByDefaultEvenWithAProvider() {
        var off = embeddings("ollama", false, new SimpleMeterRegistry());

        assertThat(off.enabled()).isFalse();
        assertThatThrownBy(() -> off.embed("t", com.nexus.api.ai.application.service.EmbeddingModel.Purpose.QUERY))
                .isInstanceOf(AiDisabledException.class);
    }

    @Test
    void retrievalNeedsTheLocalProviderAndIsMetered() {
        assertThatThrownBy(() -> embeddings("none", true, new SimpleMeterRegistry()))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("nexus.ai.provider=ollama");

        SimpleMeterRegistry meters = new SimpleMeterRegistry();
        var on = embeddings("ollama", true, meters);
        assertThat(on).isInstanceOf(MeteredEmbeddingModel.class);
        assertThat(on.enabled()).isTrue();
        assertThat(on.model()).isEqualTo("e");
        // Nothing listens on port 1: the failure is timed with its reason, never the text.
        assertThatThrownBy(() -> on.embed("secret", com.nexus.api.ai.application.service.EmbeddingModel.Purpose.QUERY))
                .isInstanceOf(com.nexus.api.ai.application.service.AiUnavailableException.class);
        assertThat(meters.get("nexus.ai.embeddings").tag("purpose", "query").tag("outcome", "connection").timer()
                .count()).isEqualTo(1);
    }
}
