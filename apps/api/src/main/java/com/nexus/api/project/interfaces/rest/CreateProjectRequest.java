package com.nexus.api.project.interfaces.rest;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;

public record CreateProjectRequest(
        @NotNull UUID organizationId,
        @NotBlank @Size(max = 150) String name,
        @NotBlank @Size(max = 20) String key,
        @Size(max = 2000) String description,
        String visibility) {
    // Exact key format (uppercase, 2-10 chars) validated by ProjectKey.of(...)
    // in the domain layer - same one-source-of-truth reasoning as
    // CreateOrganizationRequest's slug field. visibility: ORGANIZATION |
    // PRIVATE, optional - PRIVATE when omitted (ADR-014).

    public CreateProjectRequest(UUID organizationId, String name, String key, String description) {
        this(organizationId, name, key, description, null);
    }
}
