package com.nexus.api.organization.application.service;

import com.nexus.api.shared.security.ForbiddenException;

/** A member lacks {@code permission} in this organization -> 403 (ADR-013). */
public class OrganizationPermissionDeniedException extends ForbiddenException {

    public OrganizationPermissionDeniedException(OrganizationPermission permission) {
        super("Your role in this organization does not allow this action (" + permission.code() + ").");
    }
}
