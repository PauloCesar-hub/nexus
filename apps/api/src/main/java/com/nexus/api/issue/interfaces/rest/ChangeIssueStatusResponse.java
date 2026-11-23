package com.nexus.api.issue.interfaces.rest;

import java.util.UUID;

public record ChangeIssueStatusResponse(UUID id, String status, long version) {
}
