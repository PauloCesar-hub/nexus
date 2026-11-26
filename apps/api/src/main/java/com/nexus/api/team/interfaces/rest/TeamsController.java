package com.nexus.api.team.interfaces.rest;

import io.swagger.v3.oas.annotations.responses.ApiResponse;
import com.nexus.api.shared.interfaces.rest.PageResponse;
import com.nexus.api.shared.security.CurrentPrincipalHolder;
import com.nexus.api.team.application.service.TeamService;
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

/**
 * Teams of an organization (ROADMAP 8.4, ADR-041). Members are a set: PUT
 * adds, DELETE removes, both idempotent (201/204 tell whether anything changed:
 * 201 = added now, 204 = already a member / removed / was not a member).
 */
@RestController
@RequestMapping("/organizations/{organizationId}/teams")
public class TeamsController {

    private final TeamService teams;

    public TeamsController(TeamService teams) {
        this.teams = teams;
    }

    @ApiResponse(responseCode = "201", description = "Created")
    @PostMapping
    public ResponseEntity<TeamResponse> create(@PathVariable UUID organizationId,
                                               @Valid @RequestBody CreateTeamRequest request) {
        UUID caller = CurrentPrincipalHolder.require().userId();
        return ResponseEntity.status(HttpStatus.CREATED).body(TeamResponse.from(
                teams.create(organizationId, caller, request.name(), request.slug(), request.description())));
    }

    @GetMapping
    public PageResponse<TeamResponse> list(@PathVariable UUID organizationId,
                                           @RequestParam(required = false) Integer limit,
                                           @RequestParam(required = false) String cursor) {
        UUID caller = CurrentPrincipalHolder.require().userId();
        return PageResponse.from(teams.list(organizationId, caller, limit, cursor), TeamResponse::from);
    }

    @GetMapping("/{teamId}")
    public TeamResponse get(@PathVariable UUID organizationId, @PathVariable UUID teamId) {
        UUID caller = CurrentPrincipalHolder.require().userId();
        return TeamResponse.from(teams.get(organizationId, teamId, caller));
    }

    @PatchMapping("/{teamId}")
    public TeamResponse update(@PathVariable UUID organizationId, @PathVariable UUID teamId,
                               @Valid @RequestBody UpdateTeamRequest request) {
        UUID caller = CurrentPrincipalHolder.require().userId();
        return TeamResponse.from(teams.update(organizationId, teamId, caller, request.expectedVersion(),
                request.name(), request.description()));
    }

    @PostMapping("/{teamId}/archive")
    public TeamResponse archive(@PathVariable UUID organizationId, @PathVariable UUID teamId) {
        UUID caller = CurrentPrincipalHolder.require().userId();
        return TeamResponse.from(teams.archive(organizationId, teamId, caller));
    }

    @PostMapping("/{teamId}/restore")
    public TeamResponse restore(@PathVariable UUID organizationId, @PathVariable UUID teamId) {
        UUID caller = CurrentPrincipalHolder.require().userId();
        return TeamResponse.from(teams.restore(organizationId, teamId, caller));
    }

    /** Bounded (200 per team): not paginated. */
    @GetMapping("/{teamId}/members")
    public List<TeamMemberResponse> members(@PathVariable UUID organizationId, @PathVariable UUID teamId) {
        UUID caller = CurrentPrincipalHolder.require().userId();
        return teams.members(organizationId, teamId, caller).stream().map(TeamMemberResponse::from).toList();
    }

    @ApiResponse(responseCode = "201", description = "Created")
    @ApiResponse(responseCode = "204", description = "No Content")
    @PutMapping("/{teamId}/members/{userId}")
    public ResponseEntity<Void> addMember(@PathVariable UUID organizationId, @PathVariable UUID teamId,
                                          @PathVariable UUID userId) {
        UUID caller = CurrentPrincipalHolder.require().userId();
        boolean added = teams.addMember(organizationId, teamId, caller, userId);
        return added ? ResponseEntity.status(HttpStatus.CREATED).build() : ResponseEntity.noContent().build();
    }

    @ApiResponse(responseCode = "204", description = "No Content")
    @DeleteMapping("/{teamId}/members/{userId}")
    public ResponseEntity<Void> removeMember(@PathVariable UUID organizationId, @PathVariable UUID teamId,
                                             @PathVariable UUID userId) {
        UUID caller = CurrentPrincipalHolder.require().userId();
        teams.removeMember(organizationId, teamId, caller, userId);
        return ResponseEntity.noContent().build();
    }
}
