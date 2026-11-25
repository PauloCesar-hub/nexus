package com.nexus.api.team.interfaces.rest;

import com.nexus.api.team.domain.model.Team;
import java.time.Instant;
import java.util.UUID;

/** {@code description} is plain text: clients escape it (ADR-016). */
public record TeamResponse(UUID id, UUID organizationId, String name, String slug, String description, boolean archived,
                           Instant archivedAt, Instant createdAt, Instant updatedAt, long version) {

    static TeamResponse from(Team t) {
        return new TeamResponse(t.id(), t.organizationId(), t.name(), t.slug(), t.description(), t.archived(),
                t.archivedAt(), t.createdAt(), t.updatedAt(), t.version());
    }
}
