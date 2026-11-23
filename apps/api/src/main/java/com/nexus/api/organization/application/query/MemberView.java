package com.nexus.api.organization.application.query;

import java.time.Instant;
import java.util.UUID;

/** A member as shown to other members: identity summary + role + join date. */
public record MemberView(UUID userId, String email, String displayName, String role, Instant joinedAt) {
}
