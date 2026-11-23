package com.nexus.api.organization.interfaces.rest;

import java.util.UUID;

public record CreateOrganizationResponse(UUID id, String name, String slug) {
}
