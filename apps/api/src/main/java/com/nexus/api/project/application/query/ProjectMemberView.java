package com.nexus.api.project.application.query;

import java.time.Instant;
import java.util.UUID;

public record ProjectMemberView(UUID userId, String email, String displayName, Instant joinedAt) {
}
