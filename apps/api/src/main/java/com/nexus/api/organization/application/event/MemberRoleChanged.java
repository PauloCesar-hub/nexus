package com.nexus.api.organization.application.event;

import com.nexus.api.shared.application.event.IntegrationEvent;
import java.time.Instant;
import java.util.UUID;

/** ROLE_CHANGED (ROADMAP 2.2). {@code changedBy} is the acting user. */
public record MemberRoleChanged(UUID organizationId, UUID userId, String oldRole, String newRole, UUID changedBy,
                                Instant occurredAt) implements IntegrationEvent {
}
