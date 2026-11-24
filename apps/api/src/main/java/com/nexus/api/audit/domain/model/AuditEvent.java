package com.nexus.api.audit.domain.model;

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
 * One immutable audit record (ADR-024). No setters and no update path: the
 * table refuses UPDATE/DELETE/TRUNCATE (V16 trigger) anyway.
 *
 * <p>{@code metadata} holds identifiers and enum values only - never free
 * text (titles, comments) or personal data (e-mails): an append-only log
 * cannot honour an erasure request, so it must not hold what one could ask
 * to erase.
 */
@Entity
@Table(name = "audit_events")
public class AuditEvent {

    @Id
    private UUID id;

    /** Null only for platform-level events (USER_REGISTERED), ROADMAP 4.4. */
    @Column(name = "tenant_id")
    private UUID tenantId;

    @Column(name = "actor_id")
    private UUID actorId;

    @Enumerated(EnumType.STRING)
    @Column(name = "type", nullable = false, length = 100)
    private AuditEventType type;

    @Column(name = "resource_id")
    private UUID resourceId;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "metadata", nullable = false, columnDefinition = "jsonb")
    private String metadata;

    @Column(name = "occurred_at", nullable = false)
    private Instant occurredAt;

    protected AuditEvent() {
        // required by JPA
    }

    private AuditEvent(UUID tenantId, UUID actorId, AuditEventType type, UUID resourceId, String metadata,
                       Instant occurredAt) {
        if (type == null || metadata == null || occurredAt == null) {
            throw new IllegalArgumentException("type, metadata and occurredAt are required");
        }
        this.id = UUID.randomUUID();
        this.tenantId = tenantId;
        this.actorId = actorId;
        this.type = type;
        this.resourceId = resourceId;
        this.metadata = metadata;
        this.occurredAt = occurredAt;
    }

    public static AuditEvent record(UUID tenantId, UUID actorId, AuditEventType type, UUID resourceId,
                                    String metadataJson, Instant occurredAt) {
        return new AuditEvent(tenantId, actorId, type, resourceId, metadataJson, occurredAt);
    }

    public UUID id() {
        return id;
    }

    public UUID tenantId() {
        return tenantId;
    }

    public UUID actorId() {
        return actorId;
    }

    public AuditEventType type() {
        return type;
    }

    public UUID resourceId() {
        return resourceId;
    }

    public String metadata() {
        return metadata;
    }

    public Instant occurredAt() {
        return occurredAt;
    }
}
