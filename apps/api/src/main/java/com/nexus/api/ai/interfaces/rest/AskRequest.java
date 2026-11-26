package com.nexus.api.ai.interfaces.rest;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** A question about the project in the path; never logged (ADR-049). */
public record AskRequest(@NotBlank @Size(max = 2000) String question) {
}
