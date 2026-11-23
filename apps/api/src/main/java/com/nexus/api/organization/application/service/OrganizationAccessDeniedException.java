package com.nexus.api.organization.application.service;

/**
 * Raised whenever a caller tries to read an organization they either can't
 * see because it doesn't exist, or can't see because they aren't a member
 * of it. This is deliberately a single exception / single {@code 404} for
 * both cases (project brief, section 10 explicitly allows either
 * {@code 403} or {@code 404} - we've chosen {@code 404} uniformly) so a
 * non-member can't use response codes to distinguish "wrong org id" from
 * "right org id, you're just not in it" - that distinction itself is
 * tenant information leakage.
 */
public class OrganizationAccessDeniedException extends RuntimeException {

    public OrganizationAccessDeniedException() {
        super("Organization not found or not accessible");
    }
}
