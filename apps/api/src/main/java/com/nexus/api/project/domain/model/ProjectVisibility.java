package com.nexus.api.project.domain.model;

import com.nexus.api.shared.domain.DomainValidationException;
import java.util.Locale;

/**
 * Who sees a project (ADR-014). Constant names must match
 * {@code chk_projects_visibility} in V6.
 */
public enum ProjectVisibility {
    /** Every member of the organization. */
    ORGANIZATION,
    /** Project members, plus organization OWNER/ADMIN (project.manage). The default for new projects. */
    PRIVATE;

    public static ProjectVisibility parse(String raw) {
        if (raw != null) {
            String normalized = raw.trim().toUpperCase(Locale.ROOT);
            for (ProjectVisibility value : values()) {
                if (value.name().equals(normalized)) {
                    return value;
                }
            }
        }
        throw new DomainValidationException("Visibility must be ORGANIZATION or PRIVATE.");
    }
}
