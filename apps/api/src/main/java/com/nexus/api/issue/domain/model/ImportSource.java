package com.nexus.api.issue.domain.model;

import com.nexus.api.shared.domain.DomainValidationException;
import java.util.Locale;

/** Where imported issues come from (ADR-074). Names must match {@code chk_issue_import_refs_source} (V36). */
public enum ImportSource {
    GITHUB,
    GITLAB,
    CSV,
    /** A Nexus export: the external id is the id of the exported issue. */
    NEXUS;

    public static ImportSource parse(String raw) {
        if (raw != null) {
            String normalized = raw.trim().toUpperCase(Locale.ROOT);
            for (ImportSource value : values()) {
                if (value.name().equals(normalized)) {
                    return value;
                }
            }
        }
        throw new DomainValidationException("Source must be one of GITHUB, GITLAB, CSV, NEXUS.");
    }
}
