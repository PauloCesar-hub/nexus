package com.nexus.api.organization.application.service;

/**
 * Same enumeration tradeoff as {@code identity.application.service.EmailAlreadyInUseException}:
 * confirming a slug is taken does leak that *some* organization owns it.
 * Accepted here for the same reason - a create endpoint needs to tell the
 * caller why creation failed, and "silently succeed but do nothing" has
 * worse UX than the small leak. Contrast with {@code OrganizationAccessDeniedException}
 * below, which makes the opposite tradeoff for read access.
 */
public class SlugAlreadyInUseException extends RuntimeException {

    public SlugAlreadyInUseException(String slug) {
        super("Slug already in use: " + slug);
    }
}
