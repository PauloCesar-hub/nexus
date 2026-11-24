package com.nexus.api.shared.application.realtime;

import java.util.Map;
import java.util.UUID;

/**
 * Pushes small messages to connected WebSocket clients (ADR-031). Delivery
 * is best-effort and happens AFTER the current transaction commits (never for
 * work that rolled back). Payloads carry ids and enums only, plus the
 * {@code eventId} so clients can drop duplicates (delivery is at least once).
 */
public interface RealtimePublisher {

    /** To every session subscribed to {@code /topic/projects/{projectId}} that may still see the project. */
    void toProject(UUID projectId, Map<String, Object> payload);

    /** To the user's own sessions, destination {@code /user/queue/notifications}. */
    void toUserNotifications(UUID userId, Map<String, Object> payload);
}
