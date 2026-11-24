package com.nexus.api.issue.interfaces.rest;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.PositiveOrZero;

public record EditCommentRequest(@NotBlank String body, @PositiveOrZero long expectedVersion) {
}
