package com.nexus.api.organization.interfaces.rest;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record AddMemberRequest(@NotBlank @Size(max = 320) String email, @NotBlank String role) {
}
