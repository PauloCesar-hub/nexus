package com.nexus.api.project.application.service;

/**
 * Same enumeration tradeoff as {@code organization.application.service.SlugAlreadyInUseException}
 * and {@code identity...EmailAlreadyInUseException}: confirming a key is
 * taken within an org does leak that fact to anyone who's already a member
 * of that org (non-members can't even attempt this - see
 * {@code CreateProjectService}, which checks org membership first).
 */
public class ProjectKeyAlreadyInUseException extends RuntimeException {

    public ProjectKeyAlreadyInUseException(String key) {
        super("Project key already in use in this organization: " + key);
    }
}
