/**
 * Aggregates for the Organization bounded context - the tenant boundary
 * (project brief, section 10): {@code Organization}, {@code OrganizationMember},
 * {@code Role}. Mapped directly to {@code organizations},
 * {@code organization_members}, and {@code roles} - see
 * {@code identity.domain.model.User}'s Javadoc for why there's no separate
 * duplicate JPA entity per aggregate.
 */
package com.nexus.api.organization.domain.model;
