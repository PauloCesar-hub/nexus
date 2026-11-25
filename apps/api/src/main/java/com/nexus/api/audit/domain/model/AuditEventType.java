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
    COMMENT_ADDED,
    COMMENT_EDITED,
    COMMENT_DELETED,
    LABEL_CREATED,
    LABEL_UPDATED,
    LABEL_DELETED,
    ISSUE_LABEL_ADDED,
    ISSUE_LABEL_REMOVED,
    // Deployment (ROADMAP 8.1)
    ENVIRONMENT_CREATED,
    ENVIRONMENT_UPDATED,
    ENVIRONMENT_ARCHIVED,
    ENVIRONMENT_RESTORED,
    // Deployment engine (ROADMAP 8.2); status changes are made by the worker on behalf of the requester
    DEPLOYMENT_REQUESTED,
    DEPLOYMENT_STATUS_CHANGED,
    // Account security (platform level: no tenant, ROADMAP 4.5)
    LOGGED_IN,
    LOGGED_OUT,
    PASSWORD_CHANGED,
    PASSWORD_RESET,
    ACCOUNT_DEACTIVATED,
    EMAIL_VERIFIED,
    REFRESH_TOKEN_REUSE_DETECTED,
    EXTERNAL_ACCOUNT_PROVISIONED
}
