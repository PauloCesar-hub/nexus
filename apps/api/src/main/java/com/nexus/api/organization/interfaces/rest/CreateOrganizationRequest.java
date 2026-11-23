package com.nexus.api.organization.interfaces.rest;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CreateOrganizationRequest(
        @NotBlank @Size(max = 150) String name, @NotBlank @Size(max = 63) String slug) {
    // Exact slug format (lowercase, hyphen-separated) is validated by
    // Slug.of(...) in the domain layer, not duplicated here as a @Pattern -
    // one source of truth for what a valid slug looks like.
}
