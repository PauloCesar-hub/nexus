package com.nexus.api.issue.domain.model;

import java.util.List;

/** The most recently updated open issues assigned to someone, and how many there are in all. */
public record AssignedIssues(long total, List<IssueGlance> newest) {
}
