package com.nexus.api.organization.application.event;

import com.nexus.api.shared.application.event.IntegrationEvent;
import java.time.Instant;
import java.util.UUID;

public record MemberJoinedOrganization(UUID organizationId, UUID userId, UUID roleId, Instant occurredAt)
        implements IntegrationEvent {
}
