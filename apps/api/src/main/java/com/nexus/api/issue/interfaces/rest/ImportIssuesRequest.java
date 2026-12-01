package com.nexus.api.issue.interfaces.rest;

import com.nexus.api.issue.application.command.ImportIssuesCommand;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * One batch (ADR-074). Larger files are sent as several batches. {@code dryRun} is required: a
 * preview that forgot it must not become a real import.
 */
public record ImportIssuesRequest(
        @NotBlank String source,
        @NotNull Boolean dryRun,
        @NotEmpty @Size(max = 100) List<@NotNull @Valid IssueToImport> items) {

    /** What PostgreSQL text cannot hold: NUL, and half of a surrogate pair. */
    private static final String STORABLE = "[^\\x00\\p{Cs}]*";

    /*
     * OpenAPI names a schema after the simple class name, so these names must be unique in the API:
     * two records called "Item" would silently become one.
     */

    /** {@code externalId}: stable where the issue comes from, e.g. its address there. */
    public record IssueToImport(
            @NotBlank @Size(max = 300) @Pattern(regexp = "[^\\p{Cntrl}\\p{Cs}]*") String externalId,
            @NotBlank @Size(max = 255) @Pattern(regexp = STORABLE) String title,
            @Size(max = 10000) @Pattern(regexp = STORABLE) String description,
            String status,
            String priority,
            Instant createdAt,
            @Size(max = 20) List<@NotNull @Valid LabelToImport> labels) {
    }

    public record LabelToImport(@NotBlank @Size(max = 100) @Pattern(regexp = STORABLE) String name,
                            @Size(max = 7) String color) {
    }

    ImportIssuesCommand toCommand(UUID projectId, UUID callerId) {
        return new ImportIssuesCommand(projectId, callerId, source, dryRun, items.stream()
                .map(i -> new ImportIssuesCommand.Item(i.externalId(), i.title(), i.description(), i.status(),
                        i.priority(), i.createdAt(), i.labels() == null ? List.of() : i.labels().stream()
                                .map(l -> new ImportIssuesCommand.ItemLabel(l.name(), l.color())).toList()))
                .toList());
    }
}
