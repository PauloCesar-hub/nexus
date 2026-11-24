package com.nexus.api.issue.interfaces.rest;

import jakarta.validation.constraints.PositiveOrZero;

public record RestoreIssueRequest(@PositiveOrZero long expectedVersion) {
}
