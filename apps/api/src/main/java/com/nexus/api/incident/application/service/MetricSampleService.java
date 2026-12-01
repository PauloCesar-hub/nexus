package com.nexus.api.incident.application.service;

import com.nexus.api.deployment.application.service.EnvironmentService;
import com.nexus.api.incident.domain.event.MetricSampleAccepted;
import com.nexus.api.incident.domain.model.AlertRule;
import com.nexus.api.incident.domain.model.Incident;
import com.nexus.api.incident.domain.repository.AlertRuleRepository;
import com.nexus.api.incident.domain.repository.IncidentRepository;
import com.nexus.api.project.application.service.ProjectArchivedException;
import com.nexus.api.project.application.service.ProjectAccessService;
import com.nexus.api.project.application.service.ProjectRef;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Metric samples in, incidents out (ROADMAP 8.3, ADR-040). A monitoring system
 * pushes {@code (metric, value[, environment])}; every enabled rule of the
 * project the sample breaches opens an incident - unless that rule already
 * has an unresolved one. The rule row is LOCKED while deciding, so two samples
 * evaluated at once open one incident, not two (and burn no INCIDENT-n number).
 * A sample that does not breach changes nothing: people resolve incidents.
 */
@Service
public class MetricSampleService {

    private final ProjectAccessService projects;
    private final EnvironmentService environments;
    private final AlertRuleRepository rules;
    private final IncidentRepository incidents;
    private final IncidentService incidentService;
    private final ApplicationEventPublisher events;

    public MetricSampleService(ProjectAccessService projects, EnvironmentService environments,
                               AlertRuleRepository rules, IncidentRepository incidents,
                               IncidentService incidentService, ApplicationEventPublisher events) {
        this.projects = projects;
        this.environments = environments;
        this.rules = rules;
        this.incidents = incidents;
        this.incidentService = incidentService;
        this.events = events;
    }

    @Transactional
    public List<SampleOutcome> ingest(UUID projectId, UUID callerId, UUID environmentId, String metric,
                                      BigDecimal value) {
        // Most samples do not create an incident. Defer the project lock until an actual write.
        ProjectRef project = projects.refForMember(projectId, callerId);
        if (project.archived()) {
            throw new ProjectArchivedException();
        }
        if (environmentId != null && !environments.belongsTo(project.id(), environmentId)) {
            throw new InvalidEnvironmentException();
        }
        String normalizedMetric = AlertRule.validMetric(metric);
        BigDecimal normalizedValue = AlertRule.validValue(value);
        List<AlertRule> breachedRules = new ArrayList<>();
        // Take all rule locks in query order before acquiring the project lock. Two samples
        // can match different subsets of rules in the same project.
        for (AlertRule candidate : rules.findEnabled(project.id(), normalizedMetric)) {
            if (candidate.breachedBy(environmentId, normalizedValue)) {
                rules.lock(candidate.id())
                        .filter(rule -> rule.breachedBy(environmentId, normalizedValue))
                        .ifPresent(breachedRules::add);
            }
        }
        List<SampleOutcome> outcomes = new ArrayList<>();
        boolean projectLocked = false;
        for (AlertRule rule : breachedRules) {
            Optional<Incident> unresolved = incidents.findUnresolvedByRule(rule.id());
            if (unresolved.isPresent()) {
                outcomes.add(new SampleOutcome(rule.id(), unresolved.get(), false));
                continue;
            }
            if (!projectLocked) {
                projects.lockForOperationalWrite(projectId, callerId);
                projectLocked = true;
            }
            Instant now = Instant.now();
            Incident incident = incidents.insert(Incident.fromRule(rule, environmentId,
                    incidents.nextNumber(rule.organizationId()), title(rule, normalizedValue), now));
            incidentService.opened(incident, callerId, normalizedValue, now);
            outcomes.add(new SampleOutcome(rule.id(), incident, true));
        }
        // ADR-052: history is kept AFTER commit (a rolled-back ingest leaves none), off this thread.
        events.publishEvent(new MetricSampleAccepted(project.organizationId(), project.id(), environmentId,
                normalizedMetric, normalizedValue, Instant.now()));
        return outcomes;
    }

    /** Built from the rule, not from free text: e.g. "error_rate is above 5 (observed 7.2)". */
    private static String title(AlertRule rule, BigDecimal value) {
        return rule.metric() + " is " + rule.comparator().words() + " " + plain(rule.threshold())
                + " (observed " + plain(value) + ")";
    }

    /** Without the zeros the column's scale adds, and never in scientific notation. */
    private static String plain(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }
}
