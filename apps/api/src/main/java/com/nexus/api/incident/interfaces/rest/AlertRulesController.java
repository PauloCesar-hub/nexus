package com.nexus.api.incident.interfaces.rest;

import io.swagger.v3.oas.annotations.responses.ApiResponse;
import com.nexus.api.incident.application.service.AlertRuleService;
import com.nexus.api.incident.domain.model.AlertComparator;
import com.nexus.api.incident.domain.model.IncidentSeverity;
import com.nexus.api.shared.security.CurrentPrincipalHolder;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Alert rules of a project (ROADMAP 8.3, ADR-040). Bounded (100 per project): not paginated. */
@RestController
@RequestMapping("/projects/{projectId}/alert-rules")
public class AlertRulesController {

    private final AlertRuleService rules;

    public AlertRulesController(AlertRuleService rules) {
        this.rules = rules;
    }

    @ApiResponse(responseCode = "201", description = "Created")
    @PostMapping
    public ResponseEntity<AlertRuleResponse> create(@PathVariable UUID projectId,
                                                    @Valid @RequestBody CreateAlertRuleRequest request) {
        UUID caller = CurrentPrincipalHolder.require().userId();
        AlertComparator comparator = Enums.parse(AlertComparator.class, request.comparator(), "comparator",
                "GT, GTE, LT, LTE");
        IncidentSeverity severity = Enums.parse(IncidentSeverity.class, request.severity(), "severity",
                IncidentsController.SEVERITIES);
        return ResponseEntity.status(HttpStatus.CREATED).body(AlertRuleResponse.from(rules.create(projectId, caller,
                request.environmentId(), request.metric(), comparator, request.threshold(), severity)));
    }

    @GetMapping
    public List<AlertRuleResponse> list(@PathVariable UUID projectId) {
        UUID caller = CurrentPrincipalHolder.require().userId();
        return rules.list(projectId, caller).stream().map(AlertRuleResponse::from).toList();
    }

    @PostMapping("/{ruleId}/disable")
    public AlertRuleResponse disable(@PathVariable UUID projectId, @PathVariable UUID ruleId) {
        UUID caller = CurrentPrincipalHolder.require().userId();
        return AlertRuleResponse.from(rules.disable(projectId, ruleId, caller));
    }
}
