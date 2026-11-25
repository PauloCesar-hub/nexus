package com.nexus.api.ai.application.service;

import java.util.UUID;

/**
 * Who is asking and about what - fixed by the SERVER from the request path and the
 * authenticated principal, before the model runs. No tool argument can change it (ADR-050).
 */
public record AssistantScope(UUID organizationId, UUID projectId, String projectKey, UUID callerId) {
}
