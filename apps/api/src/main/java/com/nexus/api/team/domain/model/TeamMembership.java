package com.nexus.api.team.domain.model;

import java.time.Instant;
import java.util.UUID;

/** Someone in a team, and since when. */
public record TeamMembership(UUID userId, Instant addedAt) {
}
