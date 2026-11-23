package com.nexus.api.organization.interfaces.rest;

import com.nexus.api.organization.domain.model.Organization;
import java.time.Instant;
import java.util.UUID;

public record OrganizationResponse(UUID id, String name, String slug, Instant createdAt) {

    public static OrganizationResponse from(Organization organization) {
        return new OrganizationResponse(
                organization.id(), organization.name(), organization.slug().value(), organization.createdAt());
    }
}
