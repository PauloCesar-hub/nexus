package com.nexus.api.project.interfaces.rest;

import io.swagger.v3.oas.annotations.responses.ApiResponse;
import com.nexus.api.project.application.query.ListProjectMembersQuery;
import com.nexus.api.project.application.service.ProjectMembershipService;
import com.nexus.api.shared.interfaces.rest.PageResponse;
import com.nexus.api.shared.security.AuthenticatedPrincipal;
import com.nexus.api.shared.security.CurrentPrincipalHolder;
import jakarta.validation.Valid;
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

/** Project visibility and project members (ROADMAP 2.3, ADR-014). DELETE your own user id = leave. */
@RestController
@RequestMapping("/projects/{projectId}")
public class ProjectSettingsController {

    private final ProjectMembershipService membershipService;
    private final ListProjectMembersQuery listMembersQuery;

    public ProjectSettingsController(ProjectMembershipService membershipService,
                                     ListProjectMembersQuery listMembersQuery) {
        this.membershipService = membershipService;
        this.listMembersQuery = listMembersQuery;
    }

    @PatchMapping("/visibility")
    public ProjectResponse changeVisibility(@PathVariable UUID projectId,
                                            @Valid @RequestBody ChangeVisibilityRequest request) {
        AuthenticatedPrincipal caller = CurrentPrincipalHolder.require();
        return ProjectResponse.from(membershipService.changeVisibility(projectId, caller.userId(), request.visibility()));
    }

    /** The repository link behind the web client's Code button (ADR-074). */
    @PutMapping("/repository")
    public ProjectResponse changeRepository(@PathVariable UUID projectId,
                                            @Valid @RequestBody ChangeRepositoryRequest request) {
        AuthenticatedPrincipal caller = CurrentPrincipalHolder.require();
        return ProjectResponse.from(membershipService.changeRepository(projectId, caller.userId(), request.url()));
    }

    @GetMapping("/members")
    public PageResponse<ProjectMemberResponse> members(@PathVariable UUID projectId,
                                                       @RequestParam(required = false) Integer limit,
                                                       @RequestParam(required = false) String cursor) {
        AuthenticatedPrincipal caller = CurrentPrincipalHolder.require();
        return PageResponse.from(listMembersQuery.list(projectId, caller.userId(), limit, cursor),
                ProjectMemberResponse::from);
    }

    @ApiResponse(responseCode = "201", description = "Created")
    @PostMapping("/members")
    public ResponseEntity<Void> addMember(@PathVariable UUID projectId,
                                          @Valid @RequestBody AddProjectMemberRequest request) {
        AuthenticatedPrincipal caller = CurrentPrincipalHolder.require();
        membershipService.add(projectId, caller.userId(), request.email());
        return ResponseEntity.status(HttpStatus.CREATED).build();
    }

    @ApiResponse(responseCode = "204", description = "No Content")
    @DeleteMapping("/members/{userId}")
    public ResponseEntity<Void> removeMember(@PathVariable UUID projectId, @PathVariable UUID userId) {
        AuthenticatedPrincipal caller = CurrentPrincipalHolder.require();
        membershipService.remove(projectId, caller.userId(), userId);
        return ResponseEntity.noContent().build();
    }

    /** Read-only from now on; hidden from the default project listing (ADR-017). */
    @PostMapping("/archive")
    public ProjectResponse archive(@PathVariable UUID projectId) {
        AuthenticatedPrincipal caller = CurrentPrincipalHolder.require();
        return ProjectResponse.from(membershipService.setArchived(projectId, caller.userId(), true));
    }

    @PostMapping("/restore")
    public ProjectResponse restore(@PathVariable UUID projectId) {
        AuthenticatedPrincipal caller = CurrentPrincipalHolder.require();
        return ProjectResponse.from(membershipService.setArchived(projectId, caller.userId(), false));
    }
}
