package com.nexus.api.shared.domain.pagination;

import java.time.Instant;
import java.util.UUID;

/**
 * Position of the last row a client has seen: the sort timestamp plus the id
 * as tie-breaker (timestamps are not unique). The next page starts strictly
 * after this position (ADR-012).
 */
public record Keyset(Instant timestamp, UUID id) {
}
