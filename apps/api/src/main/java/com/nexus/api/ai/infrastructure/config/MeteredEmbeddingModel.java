package com.nexus.api.ai.infrastructure.config;

import com.nexus.api.ai.application.service.AiUnavailableException;
import com.nexus.api.ai.application.service.EmbeddingModel;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.util.Locale;

/**
 * {@code nexus.ai.embeddings{model, purpose=document|query, outcome}} (a timer, ADR-054).
 * The text is never measured or tagged.
 */
final class MeteredEmbeddingModel implements EmbeddingModel {

    private final EmbeddingModel delegate;
    private final MeterRegistry meters;

    MeteredEmbeddingModel(EmbeddingModel delegate, MeterRegistry meters) {
        this.delegate = delegate;
        this.meters = meters;
    }

    @Override
    public float[] embed(String text, Purpose purpose) {
        Timer.Sample sample = Timer.start(meters);
        String outcome = "error";
        try {
            float[] vector = delegate.embed(text, purpose);
            outcome = "ok";
            return vector;
        } catch (AiUnavailableException unavailable) {
            outcome = unavailable.reason();
            throw unavailable;
        } finally {
            sample.stop(meters.timer("nexus.ai.embeddings", "model", delegate.model(),
                    "purpose", purpose.name().toLowerCase(Locale.ROOT), "outcome", outcome));
        }
    }

    @Override
    public String model() {
        return delegate.model();
    }

    @Override
    public boolean enabled() {
        return delegate.enabled();
    }
}
