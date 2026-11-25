package com.nexus.api.incident.interfaces.rest;

import com.nexus.api.shared.domain.DomainValidationException;
import java.util.Locale;

/** Parses enum input case-insensitively; the error never echoes the raw input (CLAUDE.md). */
final class Enums {

    private Enums() {
    }

    static <E extends Enum<E>> E parse(Class<E> type, String raw, String field, String allowed) {
        try {
            return Enum.valueOf(type, raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException unknown) {
            throw new DomainValidationException(field + " must be one of " + allowed + ".");
        }
    }
}
