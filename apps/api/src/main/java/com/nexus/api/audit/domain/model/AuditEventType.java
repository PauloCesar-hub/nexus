package com.nexus.api.audit.domain.model;

/**
 * What can appear in the audit trail (ADR-024). Names are stored as-is and
 * are part of the API contract: rename = new value, never edit an old one.
 */
public enum AuditEventType {
    USER_REGISTERED,
    ORGANIZATION_CREATED,
    MEMBER_ADDED,
    ROLE_CHANGED,
    MEMBER_REMOVED,
    PROJECT_CREATED,
    PROJECT_VISIBILITY_CHANGED,
    PROJECT_MEMBER_ADDED,
    PROJECT_MEMBER_REMOVED,
    PROJECT_ARCHIVED,
    PROJECT_RESTORED,
    ISSUE_CREATED,
    ISSUE_UPDATED,
    ISSUE_ASSIGNED,
    ISSUE_STATUS_CHANGED,
    ISSUE_TRASHED,
    ISSUE_RESTORED,
    ISSUE_UNASSIGNED_ON_ACCESS_LOSS,
    COMMENT_ADDED
}
