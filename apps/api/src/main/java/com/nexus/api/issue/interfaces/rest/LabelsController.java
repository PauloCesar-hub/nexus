package com.nexus.api.issue.interfaces.rest;

import io.swagger.v3.oas.annotations.responses.ApiResponse;
import com.nexus.api.issue.application.service.LabelService;
import com.nexus.api.shared.security.CurrentPrincipalHolder;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Project label set (managed by project managers) and labels on issues
 * (anyone who can see the issue; idempotent). ROADMAP 2.5, ADR-016.
 */
@RestController
public class LabelsController {

    private final LabelService labelService;

    public LabelsController(LabelService labelService) {
        this.labelService = labelService;
    }

    @GetMapping("/projects/{projectId}/labels")
    public List<LabelResponse> list(@PathVariable UUID projectId) {
        UUID caller = CurrentPrincipalHolder.require().userId();
        return labelService.list(projectId, caller).stream().map(LabelResponse::from).toList();
    }

    @ApiResponse(responseCode = "201", description = "Created")
    @PostMapping("/projects/{projectId}/labels")
    public ResponseEntity<LabelResponse> create(@PathVariable UUID projectId, @RequestBody LabelRequest request) {
        UUID caller = CurrentPrincipalHolder.require().userId();
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(LabelResponse.from(labelService.create(projectId, caller, request.name(), request.color())));
    }

    @PatchMapping("/projects/{projectId}/labels/{labelId}")
    public LabelResponse update(@PathVariable UUID projectId, @PathVariable UUID labelId,
                                @RequestBody LabelRequest request) {
        UUID caller = CurrentPrincipalHolder.require().userId();
        return LabelResponse.from(labelService.update(projectId, labelId, caller, request.name(), request.color()));
    }

    @ApiResponse(responseCode = "204", description = "No Content")
    @DeleteMapping("/projects/{projectId}/labels/{labelId}")
    public ResponseEntity<Void> delete(@PathVariable UUID projectId, @PathVariable UUID labelId) {
        UUID caller = CurrentPrincipalHolder.require().userId();
        labelService.delete(projectId, labelId, caller);
        return ResponseEntity.noContent().build();
    }

    @ApiResponse(responseCode = "204", description = "No Content")
    @PostMapping("/issues/{issueId}/labels/{labelId}")
    public ResponseEntity<Void> attach(@PathVariable UUID issueId, @PathVariable UUID labelId) {
        UUID caller = CurrentPrincipalHolder.require().userId();
        labelService.attach(issueId, labelId, caller);
        return ResponseEntity.noContent().build();
    }

    @ApiResponse(responseCode = "204", description = "No Content")
    @DeleteMapping("/issues/{issueId}/labels/{labelId}")
    public ResponseEntity<Void> detach(@PathVariable UUID issueId, @PathVariable UUID labelId) {
        UUID caller = CurrentPrincipalHolder.require().userId();
        labelService.detach(issueId, labelId, caller);
        return ResponseEntity.noContent().build();
    }
}
