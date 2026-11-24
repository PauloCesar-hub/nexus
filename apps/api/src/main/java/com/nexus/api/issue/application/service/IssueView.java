package com.nexus.api.issue.application.service;

import com.nexus.api.issue.domain.model.Issue;

/** A visible issue and its project's key (for {@code KEY-123}), from ONE project read (ROADMAP 2.9). */
public record IssueView(Issue issue, String projectKey) {

    public String key() {
        return projectKey + "-" + issue.number();
    }
}
