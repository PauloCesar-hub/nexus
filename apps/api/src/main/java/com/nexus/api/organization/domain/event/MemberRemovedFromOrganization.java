package com.nexus.api.organization.domain.event;

import java.time.Instant;
import java.util.UUID;

/** A member left ({@code removedBy == userId}) or was removed by someone else. */
public record MemberRemovedFromOrganization(UUID organizationId, UUID userId, String role, UUID removedBy,
                                            Instant occurredAt) {
}
