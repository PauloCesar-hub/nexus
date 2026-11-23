package com.nexus.api.shared.domain.pagination;

import com.nexus.api.shared.domain.DomainValidationException;

/**
 * The sort orders a listing supports (ADR-012). Only timestamp columns: each
 * one is backed by a composite (owner, timestamp, id) index. Parsed from the
 * API form {@code createdAt} / {@code -createdAt} ("-" = descending).
 */
public enum TimeSort {
    CREATED_AT_DESC("-createdAt"),
    CREATED_AT_ASC("createdAt"),
    UPDATED_AT_DESC("-updatedAt"),
    UPDATED_AT_ASC("updatedAt");

    private final String apiValue;

    TimeSort(String apiValue) {
        this.apiValue = apiValue;
    }

    public String apiValue() {
        return apiValue;
    }

    public boolean descending() {
        return apiValue.startsWith("-");
    }

    public boolean byUpdatedAt() {
        return this == UPDATED_AT_DESC || this == UPDATED_AT_ASC;
    }

    public static TimeSort parse(String raw, TimeSort defaultSort) {
        if (raw == null || raw.isBlank()) {
            return defaultSort;
        }
        for (TimeSort sort : values()) {
            if (sort.apiValue.equals(raw.trim())) {
                return sort;
            }
        }
        throw new DomainValidationException("Sort must be one of createdAt, -createdAt, updatedAt, -updatedAt.");
    }
}
