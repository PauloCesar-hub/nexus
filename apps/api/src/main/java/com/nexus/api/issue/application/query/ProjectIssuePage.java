package com.nexus.api.issue.application.query;

import com.nexus.api.issue.domain.model.Issue;
import com.nexus.api.shared.application.pagination.Slice;

/**
 * A page of one project's issues plus that project's key - read once, by the
 * access check, instead of again for the response (ROADMAP 2.9).
 */
public record ProjectIssuePage(String projectKey, Slice<Issue> issues) {
}
