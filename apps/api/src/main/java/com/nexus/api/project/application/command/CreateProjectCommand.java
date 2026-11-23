package com.nexus.api.project.application.command;

import java.util.UUID;

public record CreateProjectCommand(UUID organizationId, String name, String key, String description, UUID creatorUserId) {
}
