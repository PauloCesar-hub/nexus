package com.nexus.api.ai.application.service;

/**
 * Turns text into a vector for retrieval (ROADMAP 10.3, ADR-054). Same rules as
 * {@link ChatModel}: bounded in time and size, never logs the text (tenant data), and every
 * provider failure is an {@link AiUnavailableException}.
 *
 * <p>Vectors of different {@link #model() models} live in different spaces and are never
 * compared: the index keeps the model name next to every vector.
 */
public interface EmbeddingModel {

    /** What the text is for: some models (nomic-embed-text) expect a different prefix for each. */
    enum Purpose { DOCUMENT, QUERY }

    /** A finite, non-empty vector. */
    float[] embed(String text, Purpose purpose);

    /** The model name stored with each vector, e.g. {@code nomic-embed-text}. */
    String model();

    /** False when retrieval is off ({@code nexus.ai.rag.enabled=false}): nothing is indexed or offered. */
    boolean enabled();
}
