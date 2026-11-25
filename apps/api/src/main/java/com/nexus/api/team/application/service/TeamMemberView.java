package com.nexus.api.team.application.service;

import java.time.Instant;
import java.util.UUID;

/** A team member with what other contexts may know about the user (ADR-041). */
public record TeamMemberView(UUID userId, String email, String displayName, Instant addedAt) {
}
