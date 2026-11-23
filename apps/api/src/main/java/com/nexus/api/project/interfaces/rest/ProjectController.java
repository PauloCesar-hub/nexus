package com.nexus.api.project.interfaces.rest;

import com.nexus.api.project.application.command.CreateProjectCommand;
import com.nexus.api.project.application.service.CreateProjectService;
import com.nexus.api.project.application.service.ProjectAccessService;
import com.nexus.api.project.domain.model.Project;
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
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/projects")
public class ProjectController {

    private final CreateProjectService createProjectService;
    private final ProjectAccessService projectAccessService;

    public ProjectController(CreateProjectService createProjectService, ProjectAccessService projectAccessService) {
        this.createProjectService = createProjectService;
        this.projectAccessService = projectAccessService;
    }

    @PostMapping
    public ResponseEntity<CreateProjectResponse> create(@Valid @RequestBody CreateProjectRequest request) {
        AuthenticatedPrincipal caller = CurrentPrincipalHolder.require();

        var result = createProjectService.handle(new CreateProjectCommand(
                request.organizationId(), request.name(), request.key(), request.description(), caller.userId()));

        return ResponseEntity.status(HttpStatus.CREATED)
                .body(new CreateProjectResponse(result.id(), result.organizationId(), result.name(), result.key()));
    }

    @GetMapping("/{id}")
    public ResponseEntity<ProjectResponse> get(@PathVariable UUID id) {
        AuthenticatedPrincipal caller = CurrentPrincipalHolder.require();

        Project project = projectAccessService.getForMember(id, caller.userId());

        return ResponseEntity.ok(new ProjectResponse(
                project.id(),
                project.organizationId(),
                project.name(),
                project.key().value(),
                project.description(),
                project.createdAt()));
    }
}
