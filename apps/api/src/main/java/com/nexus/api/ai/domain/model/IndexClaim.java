package com.nexus.api.ai.domain.model;

import java.util.UUID;

/** A pending index row an indexer holds until its lease expires (ADR-054). */
public record IndexClaim(UUID issueId, long revision, int attempts) {
}
