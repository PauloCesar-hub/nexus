package com.nexus.api.project.interfaces.rest;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record AddProjectMemberRequest(@NotBlank @Size(max = 320) String email) {
}
