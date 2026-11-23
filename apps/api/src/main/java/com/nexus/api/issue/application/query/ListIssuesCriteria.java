package com.nexus.api.issue.application.query;

import java.util.List;
import java.util.UUID;

/** Raw listing parameters as received from the client; parsed and validated by {@link ListIssuesQuery}. */
public record ListIssuesCriteria(List<String> statuses, List<String> priorities, UUID assigneeId,
                                 String sort, Integer limit, String cursor) {
}
