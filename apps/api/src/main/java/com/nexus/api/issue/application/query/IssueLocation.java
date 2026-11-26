package com.nexus.api.issue.application.query;

import java.util.UUID;

/** Which project an issue belongs to - ids only, for SYSTEM scans (ADR-054). */
public record IssueLocation(UUID issueId, UUID projectId) {
}
