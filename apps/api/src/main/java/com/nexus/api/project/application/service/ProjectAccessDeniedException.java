package com.nexus.api.project.application.service;

/**
 * Raised whenever a caller tries to read a project they can't see -
 * because it doesn't exist, or because they aren't a member of the
 * organization that owns it. One exception, one {@code 404}, for both
 * cases - same reasoning as {@code organization.application.service.OrganizationAccessDeniedException},
 * which this is deliberately kept indistinguishable from at the HTTP layer
 * (see {@code ProjectAccessService}).
 */
public class ProjectAccessDeniedException extends RuntimeException {

    public ProjectAccessDeniedException() {
        super("Project not found or not accessible");
    }
}
