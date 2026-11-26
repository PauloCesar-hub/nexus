package com.nexus.api.issue.application.query;

import java.util.UUID;

/** An issue's indexable text, for SYSTEM consumers (the retrieval index, ADR-054). */
public record IssueText(UUID issueId, UUID projectId, String title, String description) {
}
