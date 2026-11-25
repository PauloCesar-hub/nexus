package com.nexus.api.automation.application.service;

import com.nexus.api.automation.application.event.AutomationRan;
import com.nexus.api.automation.domain.model.Automation;
import com.nexus.api.automation.domain.model.AutomationTrigger;
import com.nexus.api.automation.domain.model.RunOutcome;
import com.nexus.api.automation.domain.repository.AutomationRepository;
import com.nexus.api.deployment.application.event.DeploymentStatusChanged;
import com.nexus.api.incident.application.event.IncidentOpened;
import com.nexus.api.incident.application.service.IncidentService;
import com.nexus.api.project.application.service.ProjectAccessService;
import com.nexus.api.shared.application.event.IntegrationEvent;
import com.nexus.api.shared.application.event.IntegrationEventConsumer;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/**
 * Runs automations (ROADMAP 8.5, ADR-042). Fed by the outbox relay: at least
 * once, unordered; this event is deduplicated by ProcessedEvents (ADR-028),
 * and every (automation, event) is CLAIMED in automation_runs before acting -
 * all in the delivery's transaction, so an action happens exactly once.
 *
 * <p>Tenant: automations are looked up by the EVENT's project, actions use the
 * event's ids - never anything else. Preconditions are boolean checks, never a
 * caught exception (a transactional bean's exception would doom the delivery).
 */
@Component
public class AutomationConsumer implements IntegrationEventConsumer {

    static final String PROJECT_ARCHIVED = "project_archived";
    static final String INCIDENT_GONE = "incident_not_found";

    private final AutomationRepository automations;
    private final ProjectAccessService projects;
    private final IncidentService incidents;
    private final ApplicationEventPublisher events;

    public AutomationConsumer(AutomationRepository automations, ProjectAccessService projects,
                              IncidentService incidents, ApplicationEventPublisher events) {
        this.automations = automations;
        this.projects = projects;
        this.incidents = incidents;
        this.events = events;
    }

    @Override
    public Set<Class<? extends IntegrationEvent>> consumes() {
        return Set.of(DeploymentStatusChanged.class, IncidentOpened.class);
    }

    @Override
    public void consume(IntegrationEvent event, UUID eventId) {
        switch (event) {
            case DeploymentStatusChanged finished when Automation.FINISHED_STATUSES.contains(finished.to()) ->
                    onDeploymentFinished(finished, eventId);
            case DeploymentStatusChanged inFlight -> {
                // not finished yet: nothing to do
            }
            case IncidentOpened opened -> onIncidentOpened(opened, eventId);
            default -> throw new IllegalArgumentException("unexpected event " + event.getClass().getSimpleName());
        }
    }

    private void onDeploymentFinished(DeploymentStatusChanged e, UUID eventId) {
        for (Automation a : automations.findEnabled(e.projectId(), AutomationTrigger.DEPLOYMENT_FINISHED)) {
            if (!a.matchesDeployment(e.to(), e.environmentId())) {
                continue;
            }
            UUID run = UUID.randomUUID();
            if (!automations.claimRun(run, a.id(), eventId, Instant.now())) {
                continue;   // already ran for this event
            }
            if (!projects.lockActive(e.projectId())) {
                finish(a, run, eventId, RunOutcome.SKIPPED, PROJECT_ARCHIVED, null);
                continue;
            }
            UUID incident = incidents.openForAutomation(e.organizationId(), e.projectId(), e.environmentId(),
                    "Deployment " + e.to() + " (automation: " + a.name() + ")", a.actionSeverity(), a.id());
            finish(a, run, eventId, RunOutcome.DONE, null, incident);
        }
    }

    private void onIncidentOpened(IncidentOpened e, UUID eventId) {
        for (Automation a : automations.findEnabled(e.projectId(), AutomationTrigger.INCIDENT_OPENED)) {
            if (!a.matchesIncident(e.severity())) {
                continue;
            }
            UUID run = UUID.randomUUID();
            if (!automations.claimRun(run, a.id(), eventId, Instant.now())) {
                continue;
            }
            if (!projects.lockActive(e.projectId())) {
                finish(a, run, eventId, RunOutcome.SKIPPED, PROJECT_ARCHIVED, e.incidentId());
                continue;
            }
            boolean noted = incidents.addAutomationNote(e.projectId(), e.incidentId(), a.actionNote());
            finish(a, run, eventId, noted ? RunOutcome.DONE : RunOutcome.SKIPPED, noted ? null : INCIDENT_GONE,
                    noted ? e.incidentId() : null);
        }
    }

    private void finish(Automation a, UUID run, UUID eventId, RunOutcome outcome, String reason, UUID incidentId) {
        automations.finishRun(run, outcome, reason, incidentId);
        events.publishEvent(new AutomationRan(a.organizationId(), a.projectId(), a.id(), eventId, outcome.name(), reason,
                incidentId, Instant.now()));
    }
}
