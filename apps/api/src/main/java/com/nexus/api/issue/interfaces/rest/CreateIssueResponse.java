package com.nexus.api.issue.interfaces.rest;

import java.util.UUID;

public record CreateIssueResponse(UUID id, UUID projectId, int number, String key, String title, String status,
                                  String priority, long version) {
}
