package com.nexus.api.organization.application.command;

import java.util.UUID;

public record CreateOrganizationCommand(String name, String slug, UUID creatorUserId) {
}
