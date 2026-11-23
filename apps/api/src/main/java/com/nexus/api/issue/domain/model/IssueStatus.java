package com.nexus.api.issue.domain.model;

/**
 * Mapped via {@code @Enumerated(EnumType.STRING)} - constant names must
 * match {@code chk_issues_status} in {@code V1__init.sql} exactly. No
 * transition rules yet (any status can move to any other); that's a
 * state-machine concern for later.
 */
public enum IssueStatus {
    BACKLOG,
    TODO,
    IN_PROGRESS,
    IN_REVIEW,
    DONE,
    CANCELLED
}
