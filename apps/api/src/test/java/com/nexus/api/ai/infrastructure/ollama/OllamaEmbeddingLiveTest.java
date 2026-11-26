package com.nexus.api.ai.infrastructure.ollama;

import static org.assertj.core.api.Assertions.assertThat;

import com.nexus.api.ai.application.service.EmbeddingModel.Purpose;
import java.net.URI;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/**
 * Against a real Ollama (opt-in: {@code NEXUS_AI_LIVE=true}, model {@code nomic-embed-text}
 * pulled). Embeddings are deterministic, but what counts as "close" belongs to the model:
 * this checks the wire format and ONE obvious ranking, not the model's quality.
 */
@EnabledIfEnvironmentVariable(named = "NEXUS_AI_LIVE", matches = "true")
class OllamaEmbeddingLiveTest {

    private final OllamaEmbeddingModel model = new OllamaEmbeddingModel(URI.create("http://127.0.0.1:11434"),
            System.getenv().getOrDefault("NEXUS_AI_LIVE_EMBEDDING_MODEL", "nomic-embed-text"), Duration.ofSeconds(2),
            Duration.ofSeconds(120), 1_048_576, 8000, "search_document: ", "search_query: ");

    @Test
    void aQuestionWithoutSharedWordsIsCloserToTheIssueItMeans() {
        float[] query = model.embed("users cannot sign in", Purpose.QUERY);
        float[] login = model.embed("Login page times out\n\nThe form spins forever after submit", Purpose.DOCUMENT);
        float[] palette = model.embed("Dark mode colors\n\nThe settings screen palette is wrong", Purpose.DOCUMENT);

        assertThat(query.length).isEqualTo(login.length).isGreaterThan(100);
        assertThat(cosine(query, login)).isGreaterThan(cosine(query, palette));
    }

    private static double cosine(float[] a, float[] b) {
        double dot = 0;
        double na = 0;
        double nb = 0;
        for (int i = 0; i < a.length; i++) {
            dot += a[i] * b[i];
            na += a[i] * a[i];
            nb += b[i] * b[i];
        }
        return dot / Math.sqrt(na * nb);
    }
}
