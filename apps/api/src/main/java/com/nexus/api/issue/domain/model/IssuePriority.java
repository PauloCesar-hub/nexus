package com.nexus.api.issue.domain.model;

import com.nexus.api.shared.domain.DomainValidationException;
import java.util.Locale;

public enum IssuePriority {
    LOW,
    MEDIUM,
    HIGH,
    CRITICAL;

    /**
     * Case-insensitive parse of client input. {@code Locale.ROOT} on purpose:
     * with a Turkish default locale, "in_progress".toUpperCase() is "İN_PROGRESS".
     */
    public static IssuePriority parse(String raw) {
        if (raw != null) {
            String normalized = raw.trim().toUpperCase(Locale.ROOT);
            for (IssuePriority value : values()) {
                if (value.name().equals(normalized)) {
                    return value;
                }
            }
        }
        throw new DomainValidationException("Priority must be one of LOW, MEDIUM, HIGH, CRITICAL.");
    }
}
