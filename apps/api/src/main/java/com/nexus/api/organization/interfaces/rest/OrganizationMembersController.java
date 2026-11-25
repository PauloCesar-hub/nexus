package com.nexus.api.organization.interfaces.rest;

import io.swagger.v3.oas.annotations.responses.ApiResponse;
import com.nexus.api.organization.application.query.ListMembersQuery;
import com.nexus.api.organization.application.service.OrganizationMembershipService;
import com.nexus.api.organization.application.service.OrganizationRole;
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
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Organization membership (ROADMAP 2.2, ADR-013). Leaving = DELETE your own user id. */
@RestController
@RequestMapping("/organizations/{organizationId}/members")
public class OrganizationMembersController {

    private final OrganizationMembershipService membershipService;
    private final ListMembersQuery listMembersQuery;

    public OrganizationMembersController(OrganizationMembershipService membershipService,
                                         ListMembersQuery listMembersQuery) {
        this.membershipService = membershipService;
        this.listMembersQuery = listMembersQuery;
    }

    @GetMapping
    public PageResponse<MemberResponse> list(@PathVariable UUID organizationId,
                                             @RequestParam(required = false) Integer limit,
                                             @RequestParam(required = false) String cursor) {
        AuthenticatedPrincipal caller = CurrentPrincipalHolder.require();
        return PageResponse.from(listMembersQuery.list(organizationId, caller.userId(), limit, cursor),
                MemberResponse::from);
    }

    @ApiResponse(responseCode = "201", description = "Created")
    @PostMapping
    public ResponseEntity<MembershipResponse> add(@PathVariable UUID organizationId,
                                                  @Valid @RequestBody AddMemberRequest request) {
        AuthenticatedPrincipal caller = CurrentPrincipalHolder.require();
        var member = membershipService.add(organizationId, caller.userId(), request.email(), request.role());
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(new MembershipResponse(member.userId(), OrganizationRole.parse(request.role()).name()));
    }

    @PatchMapping("/{userId}")
    public ResponseEntity<MembershipResponse> changeRole(@PathVariable UUID organizationId, @PathVariable UUID userId,
                                                         @Valid @RequestBody ChangeMemberRoleRequest request) {
        AuthenticatedPrincipal caller = CurrentPrincipalHolder.require();
        membershipService.changeRole(organizationId, caller.userId(), userId, request.role());
        return ResponseEntity.ok(new MembershipResponse(userId, OrganizationRole.parse(request.role()).name()));
    }

    @ApiResponse(responseCode = "204", description = "No Content")
    @DeleteMapping("/{userId}")
    public ResponseEntity<Void> remove(@PathVariable UUID organizationId, @PathVariable UUID userId) {
        AuthenticatedPrincipal caller = CurrentPrincipalHolder.require();
        membershipService.remove(organizationId, caller.userId(), userId);
        return ResponseEntity.noContent().build();
    }
}
