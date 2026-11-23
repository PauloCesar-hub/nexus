package com.nexus.api.organization.application.service;

import com.nexus.api.shared.domain.DomainValidationException;
import java.util.Locale;

/** The seeded roles (V2), as the API names them. */
public enum OrganizationRole {
    OWNER, ADMIN, MEMBER;

    public static OrganizationRole parse(String raw) {
        if (raw != null) {
            String normalized = raw.trim().toUpperCase(Locale.ROOT);
            for (OrganizationRole role : values()) {
                if (role.name().equals(normalized)) {
                    return role;
                }
            }
        }
        throw new DomainValidationException("Role must be one of OWNER, ADMIN, MEMBER.");
    }
}
