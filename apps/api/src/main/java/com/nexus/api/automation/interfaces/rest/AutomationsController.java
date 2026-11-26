package com.nexus.api.automation.interfaces.rest;

import io.swagger.v3.oas.annotations.responses.ApiResponse;
import com.nexus.api.automation.application.service.AutomationService;
import com.nexus.api.automation.domain.model.AutomationTrigger;
import com.nexus.api.shared.domain.DomainValidationException;
import com.nexus.api.shared.interfaces.rest.PageResponse;
import com.nexus.api.shared.security.CurrentPrincipalHolder;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Locale;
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

/** Automations of a project (ROADMAP 8.5, ADR-042). Bounded (50): the list is not paginated; runs are. */
@RestController
@RequestMapping("/projects/{projectId}/automations")
public class AutomationsController {

    private final AutomationService automations;

    public AutomationsController(AutomationService automations) {
        this.automations = automations;
    }

    @ApiResponse(responseCode = "201", description = "Created")
    @PostMapping
    public ResponseEntity<AutomationResponse> create(@PathVariable UUID projectId,
                                                     @Valid @RequestBody CreateAutomationRequest r) {
        UUID caller = CurrentPrincipalHolder.require().userId();
        AutomationService.Definition definition = new AutomationService.Definition(r.name(), trigger(r.trigger()),
                r.statuses(), r.environmentId(), r.minSeverity(), r.severity(), r.note());
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(AutomationResponse.from(automations.create(projectId, caller, definition)));
    }

    @GetMapping
    public List<AutomationResponse> list(@PathVariable UUID projectId) {
        UUID caller = CurrentPrincipalHolder.require().userId();
        return automations.list(projectId, caller).stream().map(AutomationResponse::from).toList();
    }

    @PostMapping("/{automationId}/enable")
    public AutomationResponse enable(@PathVariable UUID projectId, @PathVariable UUID automationId) {
        UUID caller = CurrentPrincipalHolder.require().userId();
        return AutomationResponse.from(automations.enable(projectId, automationId, caller));
    }

    @PostMapping("/{automationId}/disable")
    public AutomationResponse disable(@PathVariable UUID projectId, @PathVariable UUID automationId) {
        UUID caller = CurrentPrincipalHolder.require().userId();
        return AutomationResponse.from(automations.disable(projectId, automationId, caller));
    }

    @GetMapping("/{automationId}/runs")
    public PageResponse<AutomationRunResponse> runs(@PathVariable UUID projectId, @PathVariable UUID automationId,
                                                    @RequestParam(required = false) Integer limit,
                                                    @RequestParam(required = false) String cursor) {
        UUID caller = CurrentPrincipalHolder.require().userId();
        return PageResponse.from(automations.runs(projectId, automationId, caller, limit, cursor),
                AutomationRunResponse::from);
    }

    /** No echo of the raw input (CLAUDE.md). */
    private static AutomationTrigger trigger(String raw) {
        try {
            return AutomationTrigger.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException unknown) {
            throw new DomainValidationException("trigger must be DEPLOYMENT_FINISHED or INCIDENT_OPENED.");
        }
    }
}
