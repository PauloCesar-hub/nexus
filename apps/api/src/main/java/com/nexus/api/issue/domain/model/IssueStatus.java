package com.nexus.api.issue.domain.model;

import com.nexus.api.shared.domain.DomainValidationException;
import java.util.Locale;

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
    CANCELLED;

    /**
     * Case-insensitive parse of client input. {@code Locale.ROOT} on purpose:
     * with a Turkish default locale, "in_progress".toUpperCase() is "İN_PROGRESS".
     */
    public static IssueStatus parse(String raw) {
        if (raw != null) {
            String normalized = raw.trim().toUpperCase(Locale.ROOT);
            for (IssueStatus value : values()) {
                if (value.name().equals(normalized)) {
                    return value;
                }
            }
        }
        throw new DomainValidationException("Status must be one of BACKLOG, TODO, IN_PROGRESS, IN_REVIEW, DONE, CANCELLED.");
    }
}
