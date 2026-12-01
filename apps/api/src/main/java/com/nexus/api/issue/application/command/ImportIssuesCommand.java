package com.nexus.api.issue.application.command;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** One batch of an import (ADR-074). {@code dryRun}: every check, no write. */
public record ImportIssuesCommand(UUID projectId, UUID callerId, String source, boolean dryRun, List<Item> items) {

    public record Item(String externalId, String title, String description, String status, String priority,
                       Instant createdAt, List<ItemLabel> labels) {
    }

    public record ItemLabel(String name, String color) {
    }
}
