package com.nexus.api.issue.domain.model;

import java.io.Serializable;
import java.util.Objects;
import java.util.UUID;

/** Composite primary key of {@link IssueLabelAssignment} (issue_id, label_id). */
public class IssueLabelAssignmentKey implements Serializable {

    private UUID issueId;
    private UUID labelId;

    protected IssueLabelAssignmentKey() {
        // required by JPA
    }

    public IssueLabelAssignmentKey(UUID issueId, UUID labelId) {
        this.issueId = issueId;
        this.labelId = labelId;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        return o instanceof IssueLabelAssignmentKey other
                && Objects.equals(issueId, other.issueId) && Objects.equals(labelId, other.labelId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(issueId, labelId);
    }
}
