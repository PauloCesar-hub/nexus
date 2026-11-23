package com.nexus.api.project.application.command;

import java.util.UUID;

/** {@code visibility} may be null: new projects are PRIVATE by default (ADR-014). */
public record CreateProjectCommand(UUID organizationId, String name, String key, String description, UUID creatorUserId,
                                   String visibility) {

    public CreateProjectCommand(UUID organizationId, String name, String key, String description, UUID creatorUserId) {
        this(organizationId, name, key, description, creatorUserId, null);
    }
}
