package com.nexus.api.organization.interfaces.rest;

import io.swagger.v3.oas.annotations.responses.ApiResponse;
import com.nexus.api.organization.application.command.CreateOrganizationCommand;
import com.nexus.api.organization.application.query.ListMyOrganizationsQuery;
import com.nexus.api.organization.application.service.CreateOrganizationService;
import com.nexus.api.organization.application.service.OrganizationAccessService;
import com.nexus.api.organization.domain.model.Organization;
import com.nexus.api.shared.interfaces.rest.PageResponse;
import com.nexus.api.shared.security.AuthenticatedPrincipal;
import com.nexus.api.shared.security.CurrentPrincipalHolder;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Organization bounded context REST entry points. Every method here starts
 * by requiring an authenticated principal - there is no anonymous access
 * to any organization data, unlike {@code AuthController}'s register/login.
 */
@RestController
@RequestMapping("/organizations")
public class OrganizationController {

    private final CreateOrganizationService createOrganizationService;
    private final OrganizationAccessService organizationAccessService;
    private final ListMyOrganizationsQuery listMyOrganizationsQuery;

    public OrganizationController(
            CreateOrganizationService createOrganizationService,
            OrganizationAccessService organizationAccessService,
            ListMyOrganizationsQuery listMyOrganizationsQuery) {
        this.createOrganizationService = createOrganizationService;
        this.organizationAccessService = organizationAccessService;
        this.listMyOrganizationsQuery = listMyOrganizationsQuery;
    }

    @ApiResponse(responseCode = "201", description = "Created")
    @PostMapping
    public ResponseEntity<CreateOrganizationResponse> create(@Valid @RequestBody CreateOrganizationRequest request) {
        AuthenticatedPrincipal caller = CurrentPrincipalHolder.require();

        var result = createOrganizationService.handle(
                new CreateOrganizationCommand(request.name(), request.slug(), caller.userId()));

        return ResponseEntity.status(HttpStatus.CREATED)
                .body(new CreateOrganizationResponse(result.id(), result.name(), result.slug()));
    }

    @GetMapping("/{id}")
    public ResponseEntity<OrganizationResponse> get(@PathVariable UUID id) {
        AuthenticatedPrincipal caller = CurrentPrincipalHolder.require();

        Organization organization = organizationAccessService.getForMember(id, caller.userId());

        return ResponseEntity.ok(OrganizationResponse.from(organization));
    }

    /** The caller's organizations, newest first, keyset-paginated (ADR-012). */
    @GetMapping
    public PageResponse<OrganizationResponse> listMine(
            @RequestParam(required = false) Integer limit, @RequestParam(required = false) String cursor) {
        AuthenticatedPrincipal caller = CurrentPrincipalHolder.require();
        return PageResponse.from(listMyOrganizationsQuery.list(caller.userId(), limit, cursor),
                OrganizationResponse::from);
    }
}
