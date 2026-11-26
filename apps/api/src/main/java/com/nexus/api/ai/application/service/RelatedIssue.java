package com.nexus.api.ai.application.service;

import com.nexus.api.issue.application.query.IssueSummary;

/**
 * A retrieval hit as the model sees it (ADR-054): the issue re-read with the caller's access,
 * and how close it is to the text ({@code similarity} = 1 - cosine distance, rounded).
 */
public record RelatedIssue(double similarity, IssueSummary issue) {
}
