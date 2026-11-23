package com.nexus.api.issue.interfaces.rest;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;

public record CreateIssueRequest(
        @NotNull UUID projectId,
        @NotBlank @Size(max = 255) String title,
        @Size(max = 10000) String description,
        String priority) {
    // priority is optional; validated against IssuePriority in the application layer.
}
