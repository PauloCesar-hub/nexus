package com.nexus.api.automation.application.service;

import com.nexus.api.automation.application.event.AutomationCreated;
import com.nexus.api.automation.application.event.AutomationDisabled;
import com.nexus.api.automation.application.event.AutomationEnabled;
import com.nexus.api.automation.domain.model.Automation;
import com.nexus.api.automation.domain.model.AutomationRun;
import com.nexus.api.automation.domain.model.AutomationTrigger;
import com.nexus.api.automation.domain.repository.AutomationRepository;
import com.nexus.api.deployment.application.service.EnvironmentService;
import com.nexus.api.project.application.service.ProjectAccessService;
import com.nexus.api.project.application.service.ProjectRef;
import com.nexus.api.shared.application.pagination.Pagination;
import com.nexus.api.shared.application.pagination.Slice;
import com.nexus.api.shared.domain.DomainValidationException;
import com.nexus.api.shared.domain.pagination.Keyset;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Managing automations (ROADMAP 8.5, ADR-042): {@code project.manage} on an
 * active project; reading needs project visibility. Immutable except
 * enable/disable; at most {@value #MAX_PER_PROJECT} per project, counted under
 * the project row lock.
 */
@Service
public class AutomationService {

    public static final int MAX_PER_PROJECT = 50;

    private final ProjectAccessService projects;
    private final EnvironmentService environments;
    private final AutomationRepository automations;
    private final ApplicationEventPublisher events;

    public AutomationService(ProjectAccessService projects, EnvironmentService environments,
                             AutomationRepository automations, ApplicationEventPublisher events) {
        this.projects = projects;
        this.environments = environments;
        this.automations = automations;
        this.events = events;
    }

    /** What a request may specify; the factory for the trigger decides which fields apply. */
    public record Definition(String name, AutomationTrigger trigger, Set<String> statuses, UUID environmentId,
                             String minSeverity, String severity, String note) {
    }

    @Transactional
    public Automation create(UUID projectId, UUID callerId, Definition d) {
        ProjectRef project = projects.refForManager(projectId, callerId);   // 404 / 403
        projects.requireActive(project.id());                                // 409 + row lock for the count
        if (d.trigger() == null) {
            throw new DomainValidationException("trigger must be DEPLOYMENT_FINISHED or INCIDENT_OPENED.");
        }
        if (automations.countByProject(project.id()) >= MAX_PER_PROJECT) {
            throw new AutomationLimitReachedException();
        }
        Instant now = Instant.now();
        Automation automation = switch (d.trigger()) {
            case DEPLOYMENT_FINISHED -> {
                if (d.environmentId() != null && !environments.belongsTo(project.id(), d.environmentId())) {
                    throw new DomainValidationException("environmentId must be an environment of this project.");
                }
                rejectIfPresent(d.minSeverity(), "minSeverity", d.note(), "note");
                yield Automation.onDeploymentFinished(project.organizationId(), project.id(), d.name(), d.statuses(),
                        d.environmentId(), d.severity(), callerId, now);
            }
            case INCIDENT_OPENED -> {
                rejectIfPresent(d.severity(), "severity", d.environmentId(), "environmentId");
                if (d.statuses() != null && !d.statuses().isEmpty()) {
                    throw new DomainValidationException("statuses does not apply to INCIDENT_OPENED.");
                }
                yield Automation.onIncidentOpened(project.organizationId(), project.id(), d.name(), d.minSeverity(),
                        d.note(), callerId, now);
            }
        };
        Automation saved = automations.save(automation);
        events.publishEvent(new AutomationCreated(saved.organizationId(), saved.projectId(), saved.id(),
                saved.trigger().name(), saved.action().name(), now));
        return saved;
    }

    /** A field that belongs to the OTHER trigger is an error, not silently ignored. */
    private static void rejectIfPresent(Object a, String aName, Object b, String bName) {
        if (a != null) {
            throw new DomainValidationException(aName + " does not apply to this trigger.");
        }
        if (b != null) {
            throw new DomainValidationException(bName + " does not apply to this trigger.");
        }
    }

    @Transactional(readOnly = true)
    public List<Automation> list(UUID projectId, UUID callerId) {
        projects.refForMember(projectId, callerId);
        return automations.findByProject(projectId);
    }

    @Transactional
    public Automation enable(UUID projectId, UUID automationId, UUID callerId) {
        return toggle(projectId, automationId, callerId, true);
    }

    @Transactional
    public Automation disable(UUID projectId, UUID automationId, UUID callerId) {
        return toggle(projectId, automationId, callerId, false);
    }

    private Automation toggle(UUID projectId, UUID automationId, UUID callerId, boolean on) {
        projects.refForManager(projectId, callerId);
        if (on) {
            projects.requireActive(projectId);   // re-enabling in an archived project is a content write
        }
        Automation automation = automationOf(projectId, automationId);
        Instant now = Instant.now();
        if (!(on ? automation.enable(now) : automation.disable(now))) {
            return automation;   // idempotent: nothing to record
        }
        Automation saved = automations.save(automation);
        events.publishEvent(on
                ? new AutomationEnabled(saved.organizationId(), saved.projectId(), saved.id(), now)
                : new AutomationDisabled(saved.organizationId(), saved.projectId(), saved.id(), now));
        return saved;
    }

    @Transactional(readOnly = true)
    public Slice<AutomationRun> runs(UUID projectId, UUID automationId, UUID callerId, Integer requestedLimit,
                                     String cursor) {
        projects.refForMember(projectId, callerId);
        Automation automation = automationOf(projectId, automationId);
        int limit = Pagination.limit(requestedLimit);
        String fingerprint = Pagination.fingerprint("automation-runs", automation.id());
        Keyset after = Pagination.decode(cursor, fingerprint);
        List<AutomationRun> page = automations.runs(automation.id(), after, limit + 1);
        Function<AutomationRun, Keyset> key = r -> new Keyset(r.occurredAt(), r.id());
        return Pagination.slice(page, limit, key, fingerprint);
    }

    private Automation automationOf(UUID projectId, UUID automationId) {
        return automations.findById(automationId)
                .filter(a -> a.projectId().equals(projectId))
                .orElseThrow(AutomationNotFoundException::new);
    }
}
