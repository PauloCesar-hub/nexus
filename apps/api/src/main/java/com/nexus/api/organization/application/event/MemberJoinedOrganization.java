package com.nexus.api.organization.application.event;

import java.time.Instant;
import java.util.UUID;

public record MemberJoinedOrganization(UUID organizationId, UUID userId, UUID roleId, Instant occurredAt) {
}
