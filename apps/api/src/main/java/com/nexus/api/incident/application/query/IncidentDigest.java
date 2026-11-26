package com.nexus.api.incident.application.query;

import com.nexus.api.incident.domain.model.AlertRule;
import com.nexus.api.incident.domain.model.Incident;
import com.nexus.api.incident.domain.repository.AlertRuleRepository;
import com.nexus.api.incident.domain.model.MetricSeriesSummary;
import com.nexus.api.incident.domain.repository.IncidentRepository;
import com.nexus.api.incident.domain.repository.MetricHistory;
import com.nexus.api.project.application.service.ProjectAccessService;
import com.nexus.api.project.application.service.ProjectRef;
import com.nexus.api.shared.domain.DomainValidationException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Map;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Incidents and monitored metrics for read-only consumers acting for a caller (the
 * assistant, ADR-050). Project visibility, checked with a boolean: a refusal is
 * {@code empty()}, the same for "not visible" and "does not exist".
 */
@Service
public class IncidentDigest {

    public static final int MAX_LIMIT = 20;
    public static final int MAX_METRICS = 10;
    /** The windows a caller may ask for - a closed set, so no caller text reaches a query. */
    public static final Map<String, Duration> WINDOWS = Map.of("15m", Duration.ofMinutes(15), "1h",
            Duration.ofHours(1), "6h", Duration.ofHours(6), "24h", Duration.ofHours(24));

    private final ProjectAccessService access;
    private final IncidentRepository incidents;
    private final AlertRuleRepository rules;
    private final MetricHistory history;
    private final TransactionTemplate readOnly;

    public IncidentDigest(ProjectAccessService access, IncidentRepository incidents, AlertRuleRepository rules,
                          MetricHistory history, PlatformTransactionManager transactions) {
        this.access = access;
        this.incidents = incidents;
        this.rules = rules;
        this.history = history;
        this.readOnly = new TransactionTemplate(transactions);
        this.readOnly.setReadOnly(true);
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

    /**
     * The project's alert rules and, from the metric history (ADR-052), each queried metric's
     * last/min/max/avg/count per environment over {@code window}. {@code metric} null = the
     * metrics the rules watch (at most {@link #MAX_METRICS}). NOT {@code @Transactional}: the
     * access check and the rule reads run in one short read-only transaction that is over
     * before the history's HTTP call, which must not hold a pool connection.
     */
    public Optional<MetricsOverview> metrics(UUID projectId, UUID callerId, String metric, String window) {
        Duration duration = WINDOWS.get(window);
        if (duration == null) {
            throw new IllegalArgumentException("window must be one of " + WINDOWS.keySet());
        }
        // 1. The database, in ONE short read-only transaction - committed before any HTTP call.
        record Facts(ProjectRef project, List<MonitoredMetric> monitored) {
        }
        Facts facts = readOnly.execute(tx -> access.visibleRef(projectId, callerId)
                .map(p -> new Facts(p, rules.findByProject(projectId).stream().map(this::metric).toList()))
                .orElse(null));
        if (facts == null) {
            return Optional.empty();
        }
        List<MonitoredMetric> monitored = facts.monitored();
        // 2. The history, over HTTP, holding no connection.
        List<String> names = metric != null ? List.of(AlertRule.validMetric(metric))
                : monitored.stream().map(MonitoredMetric::metric).distinct().limit(MAX_METRICS).toList();
        List<MetricSeries> series = new ArrayList<>();
        boolean available = true;
        for (String name : names) {
            Optional<List<MetricSeriesSummary>> summaries = history.summarize(facts.project().organizationId(),
                    projectId, name, duration);
            if (summaries.isEmpty()) {
                available = false;
                break;
            }
            summaries.get().forEach(m -> series.add(new MetricSeries(m.metric(), m.environmentId(), m.last(),
                    m.min(), m.max(), m.avg(), m.samples())));
        }
        return Optional.of(new MetricsOverview(window, available, monitored, available ? series : List.of()));
    }

    /** For callers that must not see the domain (R6): is this a metric name samples can carry? */
    public static boolean isValidMetric(String raw) {
        try {
            AlertRule.validMetric(raw);
            return true;
        } catch (DomainValidationException invalid) {      // a pure function, not a transactional bean
            return false;
        }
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
