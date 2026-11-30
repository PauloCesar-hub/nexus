package com.nexus.api.issue.application.query;

import com.nexus.api.issue.domain.model.AssignedIssues;
import com.nexus.api.issue.domain.model.IssueGlance;
import com.nexus.api.issue.domain.model.IssueStatus;
import com.nexus.api.project.application.query.VisibleProjects;
import java.util.List;
import java.util.Map;

/** Everything here covers {@code projects} only: what the caller can see. */
public record IssueOverview(VisibleProjects projects, Map<IssueStatus, Long> counts, AssignedIssues assignedToMe,
                            List<IssueGlance> recentlyUpdated) {
}
