package com.nexus.api.project.interfaces.rest;

import jakarta.validation.constraints.NotBlank;

public record ChangeVisibilityRequest(@NotBlank String visibility) {
}
