package com.nexus.api.incident.application.query;

import com.nexus.api.incident.domain.model.AlertRule;
import com.nexus.api.incident.domain.model.Incident;
import com.nexus.api.incident.domain.repository.AlertRuleRepository;
import com.nexus.api.incident.domain.repository.IncidentRepository;
import com.nexus.api.project.application.service.ProjectAccessService;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Incidents and monitored metrics for read-only consumers acting for a caller (the
 * assistant, ADR-050). Project visibility, checked with a boolean: a refusal is
 * {@code empty()}, the same for "not visible" and "does not exist".
 */
@Service
public class IncidentDigest {

    public static final int MAX_LIMIT = 20;

    private final ProjectAccessService access;
    private final IncidentRepository incidents;
    private final AlertRuleRepository rules;

    public IncidentDigest(ProjectAccessService access, IncidentRepository incidents, AlertRuleRepository rules) {
        this.access = access;
        this.incidents = incidents;
        this.rules = rules;
    }

    /** Newest first. */
    @Transactional(readOnly = true)
    public Optional<List<IncidentSummary>> incidents(UUID projectId, UUID callerId, boolean unresolvedOnly,
                                                     int limit) {
        if (!access.canSee(projectId, callerId)) {
            return Optional.empty();
        }
        return Optional.of(incidents.findPage(projectId, unresolvedOnly, null, Math.clamp(limit, 1, MAX_LIMIT))
                .stream().map(IncidentDigest::summary).toList());
    }

    @Transactional(readOnly = true)
    public Optional<List<MonitoredMetric>> monitoredMetrics(UUID projectId, UUID callerId) {
        if (!access.canSee(projectId, callerId)) {
            return Optional.empty();
        }
        return Optional.of(rules.findByProject(projectId).stream().map(this::metric).toList());
    }

    private MonitoredMetric metric(AlertRule rule) {
        String open = incidents.findUnresolvedByRule(rule.id()).map(Incident::key).orElse(null);
        return new MonitoredMetric(rule.metric(), rule.comparator().name(), rule.threshold(), rule.severity().name(),
                rule.environmentId(), rule.enabled(), open);
    }

    private static IncidentSummary summary(Incident i) {
        return new IncidentSummary(i.key(), i.title(), i.severity().name(), i.status().name(), i.source().name(),
                i.environmentId(), i.openedAt(), i.acknowledgedAt(), i.mitigatedAt(), i.resolvedAt());
    }
}
