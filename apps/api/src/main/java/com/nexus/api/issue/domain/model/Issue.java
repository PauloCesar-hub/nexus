package com.nexus.api.issue.domain.model;

import com.nexus.api.shared.domain.DomainValidationException;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;

/**
 * Issue aggregate root. Belongs to exactly one Project, referenced by UUID
 * only (same cross-context decoupling as everywhere else, ADR-001).
 *
 * <p>The {@code @Version} field is the first one in this codebase exercised
 * by real concurrency - see {@code ChangeIssueStatusService}.
 */
@Entity
@Table(name = "issues")
public class Issue {

    @Id
    private UUID id;

    @Column(name = "project_id", nullable = false)
    private UUID projectId;

    @Column(name = "title", nullable = false)
    private String title;

    @Column(name = "description")
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private IssueStatus status;

    @Enumerated(EnumType.STRING)
    @Column(name = "priority", nullable = false)
    private IssuePriority priority;

    @Column(name = "assignee_id")
    private UUID assigneeId;

    @Column(name = "creator_id", nullable = false)
    private UUID creatorId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "number", nullable = false, updatable = false)
    private int number;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    @Column(name = "deleted_by")
    private UUID deletedBy;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    protected Issue() {
        // required by JPA
    }

    private Issue(UUID id, UUID projectId, int number, String title, String description, IssueStatus status,
                  IssuePriority priority, UUID creatorId, Instant createdAt, Instant now) {
        this.id = id;
        this.projectId = projectId;
        this.number = number;
        this.title = title;
        this.description = description;
        this.status = status;
        this.priority = priority;
        this.creatorId = creatorId;
        this.createdAt = createdAt;
        this.updatedAt = now;
    }

    /** {@code number} comes from the project's counter (ADR-018); never chosen by a client. */
    public static Issue create(UUID projectId, int number, String title, String description, IssuePriority priority,
                               UUID creatorId) {
        Instant now = Instant.now();
        return create(projectId, number, title, description, IssueStatus.BACKLOG, priority, creatorId, now, now);
    }

    /**
     * An issue from another platform (ADR-074). It starts in the status it had there: a first status
     * is not a transition, so {@code IssueStatusTransitions} does not apply. {@code createdAt} null = now.
     */
    public static Issue imported(UUID projectId, int number, String title, String description, IssueStatus status,
                                 IssuePriority priority, UUID creatorId, Instant createdAt) {
        Instant now = Instant.now();
        if (createdAt != null && (createdAt.isBefore(Instant.EPOCH) || createdAt.isAfter(now))) {
            throw new DomainValidationException("The creation date must be between 1970 and now.");
        }
        return create(projectId, number, title, description, status, priority, creatorId,
                createdAt == null ? now : createdAt, now);
    }

    private static Issue create(UUID projectId, int number, String title, String description, IssueStatus status,
                                IssuePriority priority, UUID creatorId, Instant createdAt, Instant now) {
        if (number < 1) {
            throw new IllegalArgumentException("number must be positive");
        }
        if (projectId == null) {
            throw new IllegalArgumentException("projectId must not be null");
        }
        if (creatorId == null) {
            throw new IllegalArgumentException("creatorId must not be null");
        }
        if (title == null || title.isBlank()) {
            throw new DomainValidationException("Title must not be blank.");
        }
        IssuePriority effectivePriority = priority == null ? IssuePriority.MEDIUM : priority;
        return new Issue(UUID.randomUUID(), projectId, number, title, description, status, effectivePriority,
                creatorId, createdAt, now);
    }

    public UUID id() { return id; }

    public UUID projectId() { return projectId; }

    /** Per-project sequence number; the human key is {@code <PROJECT_KEY>-<number>} (ADR-018). */
    public int number() { return number; }

    public String title() { return title; }

    public String description() { return description; }

    public IssueStatus status() { return status; }

    public IssuePriority priority() { return priority; }

    public UUID assigneeId() { return assigneeId; }

    public UUID creatorId() { return creatorId; }

    public Instant createdAt() { return createdAt; }

    public Instant updatedAt() { return updatedAt; }

    /** In the trash (ADR-017): invisible to everyone but project managers. */
    public boolean isDeleted() { return deletedAt != null; }

    public Instant deletedAt() { return deletedAt; }

    public UUID deletedBy() { return deletedBy; }

    public long version() { return version; }
}
