package com.nexus.api.ai.domain.model;

import java.util.UUID;

/** A nearest neighbour; {@code distance} is the cosine distance (0 = same direction, 2 = opposite). NaN = no direction. */
public record IndexHit(UUID issueId, double distance) {
}
