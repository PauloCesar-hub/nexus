package com.nexus.api.project.domain.event;

import java.time.Instant;
import java.util.UUID;

public record ProjectVisibilityChanged(UUID organizationId, UUID projectId, String oldVisibility, String newVisibility,
                                      UUID changedBy, Instant occurredAt) {
}
