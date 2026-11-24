package com.nexus.api.issue.domain.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.util.UUID;

/**
 * Read-side mapping of {@code issue_label_assignments}, used only to batch-load
 * labels for many issues in one JPQL query. Writes go through idempotent
 * native statements in the label repository.
 */
@Entity
@Table(name = "issue_label_assignments")
@IdClass(IssueLabelAssignmentKey.class)
public class IssueLabelAssignment {

    @Id
    @Column(name = "issue_id", nullable = false)
    private UUID issueId;

    @Id
    @Column(name = "label_id", nullable = false)
    private UUID labelId;

    protected IssueLabelAssignment() {
        // required by JPA
    }

    public UUID issueId() {
        return issueId;
    }

    public UUID labelId() {
        return labelId;
    }
}
