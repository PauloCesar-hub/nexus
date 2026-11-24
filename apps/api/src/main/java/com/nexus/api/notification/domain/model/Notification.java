package com.nexus.api.notification.domain.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * One in-app notification (ADR-029). Created only by the notification consumer
 * (insert-if-absent in the repository); the only change afterwards is
 * {@code read_at}, through a conditional UPDATE.
 */
@Entity
@Table(name = "notifications")
public class Notification {

    @Id
    private UUID id;

    @Column(name = "recipient_id", nullable = false)
    private UUID recipientId;

    @Column(name = "tenant_id", nullable = false)
    private UUID tenantId;

    @Enumerated(EnumType.STRING)
    @Column(name = "type", nullable = false, length = 40)
    private NotificationType type;

    @Column(name = "issue_id", nullable = false)
    private UUID issueId;

    @Column(name = "project_id", nullable = false)
    private UUID projectId;

    @Column(name = "actor_id")
    private UUID actorId;

    @Column(name = "event_id", nullable = false)
    private UUID eventId;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "data", nullable = false, columnDefinition = "jsonb")
    private String data;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "read_at")
    private Instant readAt;

    protected Notification() {
        // required by JPA
    }

    private Notification(UUID recipientId, UUID tenantId, NotificationType type, UUID issueId, UUID projectId,
                         UUID actorId, UUID eventId, String data, Instant createdAt) {
        this.id = UUID.randomUUID();
        this.recipientId = recipientId;
        this.tenantId = tenantId;
        this.type = type;
        this.issueId = issueId;
        this.projectId = projectId;
        this.actorId = actorId;
        this.eventId = eventId;
        this.data = data;
        this.createdAt = createdAt;
    }

    public static Notification of(UUID recipientId, UUID tenantId, NotificationType type, UUID issueId,
                                  UUID projectId, UUID actorId, UUID eventId, String dataJson, Instant createdAt) {
        if (recipientId == null || tenantId == null || type == null || issueId == null || projectId == null
                || eventId == null || dataJson == null || createdAt == null) {
            throw new IllegalArgumentException("incomplete notification");
        }
        return new Notification(recipientId, tenantId, type, issueId, projectId, actorId, eventId, dataJson, createdAt);
    }

    public UUID id() {
        return id;
    }

    public UUID recipientId() {
        return recipientId;
    }

    public UUID tenantId() {
        return tenantId;
    }

    public NotificationType type() {
        return type;
    }

    public UUID issueId() {
        return issueId;
    }

    public UUID projectId() {
        return projectId;
    }

    public UUID actorId() {
        return actorId;
    }

    public UUID eventId() {
        return eventId;
    }

    public String data() {
        return data;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant readAt() {
        return readAt;
    }
}
