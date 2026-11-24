package com.nexus.api.organization.application.event;

import java.time.Instant;
import java.util.UUID;

/**
 * Published in-process (same caveat as {@code identity.application.event.UserRegistered}
 * - not yet outbox-backed).
 */
public record OrganizationCreated(UUID organizationId, String name, String slug, Instant occurredAt) {
}
