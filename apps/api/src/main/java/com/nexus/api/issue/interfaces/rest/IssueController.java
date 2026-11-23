package com.nexus.api.issue.interfaces.rest;

import com.nexus.api.issue.application.command.ChangeIssueStatusCommand;
import com.nexus.api.issue.application.command.CreateIssueCommand;
import com.nexus.api.issue.application.service.ChangeIssueStatusService;
import com.nexus.api.issue.application.service.CreateIssueService;
import com.nexus.api.issue.application.service.IssueAccessService;
import com.nexus.api.issue.domain.model.Issue;
import com.nexus.api.shared.security.AuthenticatedPrincipal;
import com.nexus.api.shared.security.CurrentPrincipalHolder;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/issues")
public class IssueController {

    private final CreateIssueService createIssueService;
    private final IssueAccessService issueAccessService;
    private final ChangeIssueStatusService changeIssueStatusService;

    public IssueController(
            CreateIssueService createIssueService,
            IssueAccessService issueAccessService,
            ChangeIssueStatusService changeIssueStatusService) {
        this.createIssueService = createIssueService;
        this.issueAccessService = issueAccessService;
        this.changeIssueStatusService = changeIssueStatusService;
    }

    @PostMapping
    public ResponseEntity<CreateIssueResponse> create(@Valid @RequestBody CreateIssueRequest request) {
        AuthenticatedPrincipal caller = CurrentPrincipalHolder.require();

        var result = createIssueService.handle(new CreateIssueCommand(
                request.projectId(), request.title(), request.description(), request.priority(), caller.userId()));

        return ResponseEntity.status(HttpStatus.CREATED)
                .body(new CreateIssueResponse(
                        result.id(), result.projectId(), result.title(), result.status(), result.priority(), result.version()));
    }

    @GetMapping("/{id}")
    public ResponseEntity<IssueResponse> get(@PathVariable UUID id) {
        AuthenticatedPrincipal caller = CurrentPrincipalHolder.require();

        Issue issue = issueAccessService.getForMember(id, caller.userId());

        return ResponseEntity.ok(new IssueResponse(
                issue.id(),
                issue.projectId(),
                issue.title(),
                issue.description(),
                issue.status().name(),
                issue.priority().name(),
                issue.assigneeId(),
                issue.creatorId(),
                issue.createdAt(),
                issue.version()));
    }

    @PatchMapping("/{id}/status")
    public ResponseEntity<ChangeIssueStatusResponse> changeStatus(
            @PathVariable UUID id, @Valid @RequestBody ChangeIssueStatusRequest request) {
        AuthenticatedPrincipal caller = CurrentPrincipalHolder.require();

        var result = changeIssueStatusService.handle(
                new ChangeIssueStatusCommand(id, request.status(), request.expectedVersion(), caller.userId()));

        return ResponseEntity.ok(new ChangeIssueStatusResponse(result.issueId(), result.status(), result.version()));
    }
}
