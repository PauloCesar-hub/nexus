package com.nexus.api.issue.interfaces.rest;

import jakarta.validation.constraints.NotBlank;

public record CommentRequest(@NotBlank String body) {
}
