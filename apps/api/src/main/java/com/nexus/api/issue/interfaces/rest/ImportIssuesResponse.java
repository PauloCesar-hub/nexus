package com.nexus.api.issue.interfaces.rest;

import com.nexus.api.issue.application.service.ImportIssuesService.ImportResult;
import java.util.List;

/**
 * {@code created} and {@code alreadyImported} count this batch; after a dry run, what an import
 * would do. {@code key} is set only for an issue that was really created.
 */
public record ImportIssuesResponse(boolean dryRun, int created, int alreadyImported, List<String> newLabels,
                                   List<ImportedIssue> items) {

    public record ImportedIssue(String externalId, boolean created, String key) {
    }

    static ImportIssuesResponse from(ImportResult result, boolean dryRun) {
        List<ImportedIssue> items = result.items().stream().map(o -> new ImportedIssue(o.externalId(), o.created(), o.key())).toList();
        int created = (int) items.stream().filter(ImportedIssue::created).count();
        return new ImportIssuesResponse(dryRun, created, items.size() - created, result.newLabels(), items);
    }
}
