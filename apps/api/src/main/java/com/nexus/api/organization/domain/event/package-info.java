/**
 * Domain events raised by the Organization bounded context
 * ({@code OrganizationCreated}, {@code MemberJoinedOrganization}).
 * Published in-process today - see {@code identity.application.event.UserRegistered}'s
 * Javadoc for the same not-yet-outbox-backed caveat, which applies here too.
 */
package com.nexus.api.organization.domain.event;
