package com.nexus.api.project.application.service;

import java.util.UUID;

/**
 * What other contexts may know about a project they were granted access to
 * (ROADMAP 2.9). Returned BY the access check, so a caller that also needs the
 * key does not read the project a second time. Never contains the entity -
 * other contexts reference projects by id (rule R6).
 */
public record ProjectRef(UUID id, UUID organizationId, String key, boolean archived) {
}
