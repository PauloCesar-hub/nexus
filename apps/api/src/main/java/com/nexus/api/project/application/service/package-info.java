/**
 * Application services for Project: {@code CreateProjectService} (checks
 * org membership via {@code organization.application.service.OrganizationAccessService}
 * before creating) and {@code ProjectAccessService} (resolves the project,
 * then re-checks tenant membership against ITS organization - the pattern
 * promised in {@code OrganizationAccessService}'s own Javadoc).
 */
package com.nexus.api.project.application.service;
