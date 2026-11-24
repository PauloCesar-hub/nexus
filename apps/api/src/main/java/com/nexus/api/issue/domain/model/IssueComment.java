package com.nexus.api.issue.domain.model;

import com.nexus.api.shared.domain.DomainValidationException;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;

/**
 * A comment on an issue (ROADMAP 2.5, ADR-016). The body is PLAIN TEXT, stored
 * as sent: the API never renders it as HTML, and clients must display it as
 * text (escape it) - otherwise a comment becomes stored XSS.
 * Edits are version-conditioned UPDATEs (ADR-002), never load-modify-save.
 */
@Entity
@Table(name = "issue_comments")
public class IssueComment {

    public static final int MAX_BODY = 10_000;

    @Id
    private UUID id;

    @Column(name = "issue_id", nullable = false)
    private UUID issueId;

    @Column(name = "author_id", nullable = false)
    private UUID authorId;

    @Column(name = "body", nullable = false)
    private String body;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    protected IssueComment() {
        // required by JPA
    }

    private IssueComment(UUID id, UUID issueId, UUID authorId, String body, Instant now) {
        this.id = id;
        this.issueId = issueId;
        this.authorId = authorId;
        this.body = body;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public static IssueComment write(UUID issueId, UUID authorId, String body) {
        if (issueId == null || authorId == null) {
            throw new IllegalArgumentException("issueId and authorId are required");
        }
        return new IssueComment(UUID.randomUUID(), issueId, authorId, validBody(body), Instant.now());
    }

    /** @throws DomainValidationException if blank or longer than {@value #MAX_BODY} characters */
    public static String validBody(String body) {
        if (body == null || body.isBlank()) {
            throw new DomainValidationException("Comment must not be blank.");
        }
        if (body.length() > MAX_BODY) {
            throw new DomainValidationException("Comment must be at most " + MAX_BODY + " characters.");
        }
        return body;
    }

    public UUID id() {
        return id;
    }

    public UUID issueId() {
        return issueId;
    }

    public UUID authorId() {
        return authorId;
    }

    public String body() {
        return body;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant updatedAt() {
        return updatedAt;
    }

    public long version() {
        return version;
    }
}
