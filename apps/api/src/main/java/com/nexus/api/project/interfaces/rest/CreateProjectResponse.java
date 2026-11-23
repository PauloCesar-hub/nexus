package com.nexus.api.project.interfaces.rest;

import java.util.UUID;

public record CreateProjectResponse(UUID id, UUID organizationId, String name, String key, String visibility) {
}
