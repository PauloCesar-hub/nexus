package com.nexus.api.notification.application.query;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** A notification as the API shows it (ADR-029): ids and enums; the client fetches the issue. */
public record NotificationView(UUID id, String type, UUID organizationId, UUID projectId, UUID issueId, UUID actorId,
                               Map<String, Object> data, Instant createdAt, Instant readAt) {
}
