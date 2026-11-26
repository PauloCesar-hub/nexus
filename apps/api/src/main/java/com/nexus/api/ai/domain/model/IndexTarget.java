package com.nexus.api.ai.domain.model;

import java.util.UUID;

/** An issue to (re)index; its tenant comes from the issue's project, never from an event or a client (ADR-054). */
public record IndexTarget(UUID issueId, UUID organizationId, UUID projectId) {
}
