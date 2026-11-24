package com.nexus.api.issue.interfaces.rest;

import jakarta.validation.constraints.PositiveOrZero;
import java.util.UUID;

/** {@code assigneeId} null = unassign. */
public record AssignIssueRequest(UUID assigneeId, @PositiveOrZero long expectedVersion) {
}
