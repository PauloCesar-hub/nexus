package com.nexus.api.issue.interfaces.rest;

import com.nexus.api.issue.application.command.ChangeIssueStatusCommand;
import com.nexus.api.issue.application.command.CreateIssueCommand;
import com.nexus.api.issue.application.query.IssueLabels;
import com.nexus.api.issue.application.service.ChangeIssueStatusService;
import com.nexus.api.issue.application.service.CreateIssueService;
import com.nexus.api.issue.application.service.EditIssueService;
import com.nexus.api.issue.application.service.IssueAccessService;
import com.nexus.api.issue.application.service.IssueTrashService;
import com.nexus.api.issue.domain.model.Issue;
import com.nexus.api.project.application.service.ProjectIssueKeys;
import com.nexus.api.shared.security.AuthenticatedPrincipal;
import com.nexus.api.shared.security.CurrentPrincipalHolder;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/issues")
public class IssueController {

    private final CreateIssueService createIssueService;
    private final IssueAccessService issueAccessService;
    private final ChangeIssueStatusService changeIssueStatusService;
    private final EditIssueService editIssueService;
    private final IssueLabels issueLabels;
    private final IssueTrashService issueTrashService;
    private final ProjectIssueKeys projectIssueKeys;

    public IssueController(
            CreateIssueService createIssueService,
            IssueAccessService issueAccessService,
            ChangeIssueStatusService changeIssueStatusService,
            EditIssueService editIssueService,
            IssueLabels issueLabels,
            IssueTrashService issueTrashService,
            ProjectIssueKeys projectIssueKeys) {
        this.createIssueService = createIssueService;
        this.issueAccessService = issueAccessService;
        this.changeIssueStatusService = changeIssueStatusService;
        this.editIssueService = editIssueService;
        this.issueLabels = issueLabels;
        this.issueTrashService = issueTrashService;
        this.projectIssueKeys = projectIssueKeys;
    }

    @PostMapping
    public ResponseEntity<CreateIssueResponse> create(@Valid @RequestBody CreateIssueRequest request) {
        AuthenticatedPrincipal caller = CurrentPrincipalHolder.require();

        var result = createIssueService.handle(new CreateIssueCommand(
                request.projectId(), request.title(), request.description(), request.priority(), caller.userId()));

        return ResponseEntity.status(HttpStatus.CREATED)
                .body(new CreateIssueResponse(result.id(), result.projectId(), result.number(), result.key(),
                        result.title(), result.status(), result.priority(), result.version()));
    }

    @GetMapping("/{id}")
    public ResponseEntity<IssueResponse> get(@PathVariable UUID id) {
        AuthenticatedPrincipal caller = CurrentPrincipalHolder.require();

        Issue issue = issueAccessService.getForMember(id, caller.userId());

        return ResponseEntity.ok(withLabels(issue));
    }

    @PatchMapping("/{id}/status")
    public ResponseEntity<ChangeIssueStatusResponse> changeStatus(
            @PathVariable UUID id, @Valid @RequestBody ChangeIssueStatusRequest request) {
        AuthenticatedPrincipal caller = CurrentPrincipalHolder.require();

        var result = changeIssueStatusService.handle(
                new ChangeIssueStatusCommand(id, request.status(), request.expectedVersion(), caller.userId()));

        return ResponseEntity.ok(new ChangeIssueStatusResponse(result.issueId(), result.status(), result.version()));
    }

    /** Title / description / priority, partial, version-checked (ROADMAP 2.4). Returns the issue as stored. */
    @PatchMapping("/{id}")
    public IssueResponse update(@PathVariable UUID id, @Valid @RequestBody UpdateIssueRequest request) {
        AuthenticatedPrincipal caller = CurrentPrincipalHolder.require();
        editIssueService.updateDetails(id, caller.userId(), request.title(), request.description(),
                request.priority(), request.expectedVersion());
        return withLabels(issueAccessService.getForMember(id, caller.userId()));
    }

    /** Assign or unassign (assigneeId null), version-checked (ROADMAP 2.4). */
    @PutMapping("/{id}/assignee")
    public IssueResponse assign(@PathVariable UUID id, @Valid @RequestBody AssignIssueRequest request) {
        AuthenticatedPrincipal caller = CurrentPrincipalHolder.require();
        editIssueService.assign(id, caller.userId(), request.assigneeId(), request.expectedVersion());
        return withLabels(issueAccessService.getForMember(id, caller.userId()));
    }

    /** Move to the trash: project managers, version-checked (ADR-017). */
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> trash(@PathVariable UUID id, @RequestParam long expectedVersion) {
        AuthenticatedPrincipal caller = CurrentPrincipalHolder.require();
        issueTrashService.trash(id, caller.userId(), expectedVersion);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/restore")
    public IssueResponse restore(@PathVariable UUID id, @Valid @RequestBody RestoreIssueRequest request) {
        AuthenticatedPrincipal caller = CurrentPrincipalHolder.require();
        issueTrashService.restore(id, caller.userId(), request.expectedVersion());
        return withLabels(issueAccessService.getForMember(id, caller.userId()));
    }

    private IssueResponse withLabels(Issue issue) {
        return IssueResponse.from(issue, projectIssueKeys.keyOf(issue.projectId()),
                issueLabels.of(List.of(issue.id())).get(issue.id()));
    }
}
