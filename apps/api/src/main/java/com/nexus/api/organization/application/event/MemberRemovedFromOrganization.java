package com.nexus.api.organization.application.event;

import com.nexus.api.shared.application.event.IntegrationEvent;
import java.time.Instant;
import java.util.UUID;

/**
 * A member left ({@code removedBy == userId}) or was removed by someone else.
 *
 * <p>An INTEGRATION event: other contexts consume it (the project context
 * drops the user's project memberships in this organization, ADR-014), so it
 * lives in the application layer - architecture rule R6 forbids depending on
 * another context's domain. Consume only AFTER_COMMIT (ADR-008).
 */
public record MemberRemovedFromOrganization(UUID organizationId, UUID userId, String role, UUID removedBy,
                                            Instant occurredAt) implements IntegrationEvent {
}
