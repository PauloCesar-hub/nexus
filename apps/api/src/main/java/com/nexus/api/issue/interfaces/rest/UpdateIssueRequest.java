package com.nexus.api.issue.interfaces.rest;

import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

/**
 * Partial update (ADR-015): omitted/null fields stay unchanged; an empty
 * {@code description} clears it. {@code expectedVersion} is mandatory (ADR-002).
 */
public record UpdateIssueRequest(@Size(max = 255) String title, @Size(max = 10000) String description,
                                 String priority, @PositiveOrZero long expectedVersion) {
}
