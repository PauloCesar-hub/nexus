package com.nexus.api.organization.interfaces.rest;

import jakarta.validation.constraints.NotBlank;

public record ChangeMemberRoleRequest(@NotBlank String role) {
}
