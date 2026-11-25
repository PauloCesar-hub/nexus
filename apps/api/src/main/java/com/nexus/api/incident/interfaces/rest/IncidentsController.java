package com.nexus.api.incident.interfaces.rest;

import io.swagger.v3.oas.annotations.responses.ApiResponse;
import com.nexus.api.incident.application.service.IncidentService;
import com.nexus.api.incident.domain.model.IncidentSeverity;
import com.nexus.api.incident.domain.model.IncidentStatus;
import com.nexus.api.shared.interfaces.rest.PageResponse;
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

/** Incidents of a project (ROADMAP 8.3, ADR-040). */
@RestController
@RequestMapping("/projects/{projectId}/incidents")
public class IncidentsController {

    static final String SEVERITIES = "SEV1, SEV2, SEV3, SEV4";

    private final IncidentService incidents;

    public IncidentsController(IncidentService incidents) {
        this.incidents = incidents;
    }

    @ApiResponse(responseCode = "201", description = "Created")
    @PostMapping
    public ResponseEntity<IncidentResponse> open(@PathVariable UUID projectId,
                                                 @Valid @RequestBody OpenIncidentRequest request) {
        UUID caller = CurrentPrincipalHolder.require().userId();
        IncidentSeverity severity = request.severity() == null ? null
                : Enums.parse(IncidentSeverity.class, request.severity(), "severity", SEVERITIES);
        return ResponseEntity.status(HttpStatus.CREATED).body(IncidentResponse.from(
                incidents.open(projectId, caller, request.title(), severity, request.environmentId())));
    }

    @GetMapping
    public PageResponse<IncidentResponse> list(@PathVariable UUID projectId,
                                               @RequestParam(defaultValue = "false") boolean unresolvedOnly,
                                               @RequestParam(required = false) Integer limit,
                                               @RequestParam(required = false) String cursor) {
        UUID caller = CurrentPrincipalHolder.require().userId();
        return PageResponse.from(incidents.list(projectId, caller, unresolvedOnly, limit, cursor),
                IncidentResponse::from);
    }

    @GetMapping("/{incidentId}")
    public IncidentResponse get(@PathVariable UUID projectId, @PathVariable UUID incidentId) {
        UUID caller = CurrentPrincipalHolder.require().userId();
        return IncidentResponse.from(incidents.get(projectId, incidentId, caller));
    }

    @PostMapping("/{incidentId}/status")
    public IncidentResponse changeStatus(@PathVariable UUID projectId, @PathVariable UUID incidentId,
                                         @Valid @RequestBody ChangeIncidentStatusRequest request) {
        UUID caller = CurrentPrincipalHolder.require().userId();
        IncidentStatus to = Enums.parse(IncidentStatus.class, request.status(), "status",
                "OPEN, ACKNOWLEDGED, INVESTIGATING, MITIGATED, RESOLVED");
        return IncidentResponse.from(incidents.changeStatus(projectId, incidentId, caller, to,
                request.expectedVersion()));
    }

    @ApiResponse(responseCode = "201", description = "Created")
    @PostMapping("/{incidentId}/notes")
    public ResponseEntity<TimelineEntryResponse> addNote(@PathVariable UUID projectId, @PathVariable UUID incidentId,
                                                         @Valid @RequestBody NoteRequest request) {
        UUID caller = CurrentPrincipalHolder.require().userId();
        return ResponseEntity.status(HttpStatus.CREATED).body(TimelineEntryResponse.from(
                incidents.addNote(projectId, incidentId, caller, request.text())));
    }

    @GetMapping("/{incidentId}/timeline")
    public PageResponse<TimelineEntryResponse> timeline(@PathVariable UUID projectId, @PathVariable UUID incidentId,
                                                        @RequestParam(required = false) Integer limit,
                                                        @RequestParam(required = false) String cursor) {
        UUID caller = CurrentPrincipalHolder.require().userId();
        return PageResponse.from(incidents.timeline(projectId, incidentId, caller, limit, cursor),
                TimelineEntryResponse::from);
    }
}
