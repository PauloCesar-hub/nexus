package com.nexus.api.issue.domain.model;

import java.time.Instant;
import java.util.UUID;

/** One line of an issue overview: no description, so the query stays small. */
public record IssueGlance(UUID id, UUID projectId, int number, String title, IssueStatus status,
                          IssuePriority priority, Instant updatedAt) {
}
