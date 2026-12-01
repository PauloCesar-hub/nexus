package com.nexus.api.issue.interfaces.rest;

import com.nexus.api.issue.application.service.ImportIssuesService;
import com.nexus.api.shared.security.CurrentPrincipalHolder;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Import of issues from other platforms (ADR-074): project managers, up to 100 per call, safe to repeat. */
@RestController
public class IssueImportController {

    private final ImportIssuesService importIssuesService;

    public IssueImportController(ImportIssuesService importIssuesService) {
        this.importIssuesService = importIssuesService;
    }

    @PostMapping("/projects/{projectId}/issue-imports")
    public ImportIssuesResponse importIssues(@PathVariable UUID projectId,
                                             @Valid @RequestBody ImportIssuesRequest request) {
        UUID caller = CurrentPrincipalHolder.require().userId();
        return ImportIssuesResponse.from(importIssuesService.handle(request.toCommand(projectId, caller)),
                request.dryRun());
    }
}
