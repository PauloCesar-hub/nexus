package com.nexus.api.ai.infrastructure.config;

import com.nexus.api.ai.application.service.AiDisabledException;
import com.nexus.api.ai.application.service.EmbeddingModel;

/** Retrieval off (the default, ADR-054): nothing is indexed and the tool is not offered. */
final class DisabledEmbeddingModel implements EmbeddingModel {

    @Override
    public float[] embed(String text, Purpose purpose) {
        throw new AiDisabledException();
    }

    @Override
    public String model() {
        return "none";
    }

    @Override
    public boolean enabled() {
        return false;
    }
}
