package com.nexus.api.incident.application.service;

import com.nexus.api.deployment.application.service.EnvironmentService;
import com.nexus.api.incident.application.event.AlertRuleCreated;
import com.nexus.api.incident.application.event.AlertRuleDisabled;
import com.nexus.api.incident.domain.model.AlertComparator;
import com.nexus.api.incident.domain.model.AlertRule;
import com.nexus.api.incident.domain.model.IncidentSeverity;
import com.nexus.api.incident.domain.repository.AlertRuleRepository;
import com.nexus.api.project.application.service.ProjectAccessService;
import com.nexus.api.project.application.service.ProjectRef;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Alert rules (ROADMAP 8.3, ADR-040): what opens incidents automatically -
 * managed by project managers (a bad rule pages people). At most
 * {@value #MAX_PER_PROJECT} per project, counted under the project row lock.
 */
@Service
public class AlertRuleService {

    public static final int MAX_PER_PROJECT = 100;

    private final ProjectAccessService projects;
    private final EnvironmentService environments;
    private final AlertRuleRepository rules;
    private final ApplicationEventPublisher events;

    public AlertRuleService(ProjectAccessService projects, EnvironmentService environments, AlertRuleRepository rules,
                            ApplicationEventPublisher events) {
        this.projects = projects;
        this.environments = environments;
        this.rules = rules;
        this.events = events;
    }

    @Transactional
    public AlertRule create(UUID projectId, UUID callerId, UUID environmentId, String metric,
                            AlertComparator comparator, BigDecimal threshold, IncidentSeverity severity) {
        ProjectRef project = projects.refForManager(projectId, callerId);   // 404 / 403
        projects.requireActive(project.id());                                // 409 + row lock for the count
        if (environmentId != null && !environments.belongsTo(project.id(), environmentId)) {
            throw new InvalidEnvironmentException();
        }
        if (rules.countByProject(project.id()) >= MAX_PER_PROJECT) {
            throw new AlertRuleLimitReachedException();
        }
        Instant now = Instant.now();
        AlertRule rule = rules.save(AlertRule.create(project.organizationId(), project.id(), environmentId, metric,
                comparator, threshold, severity, callerId, now));
        events.publishEvent(new AlertRuleCreated(rule.organizationId(), rule.projectId(), rule.id(),
                rule.severity().name(), now));
        return rule;
    }

    @Transactional(readOnly = true)
    public List<AlertRule> list(UUID projectId, UUID callerId) {
        projects.refForMember(projectId, callerId);
        return rules.findByProject(projectId);
    }

    /** Idempotent. An incident it already opened stays open: people resolve incidents, not rule edits. */
    @Transactional
    public AlertRule disable(UUID projectId, UUID ruleId, UUID callerId) {
        projects.refForManager(projectId, callerId);
        AlertRule rule = rules.findById(ruleId)
                .filter(r -> r.projectId().equals(projectId))
                .orElseThrow(AlertRuleNotFoundException::new);
        Instant now = Instant.now();
        if (rule.disable(now)) {
            rule = rules.save(rule);
            events.publishEvent(new AlertRuleDisabled(rule.organizationId(), rule.projectId(), rule.id(), now));
        }
        return rule;
    }
}
